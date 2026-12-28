package io.github.xiaotang.novartc.server.social;

import io.github.xiaotang.novartc.common.exception.ApplicationException;
import io.github.xiaotang.novartc.common.util.StringUtil;
import io.github.xiaotang.novartc.server.mapper.SocialWriteMapper;
import io.github.xiaotang.novartc.server.mapper.SocialWriteMapper.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

import static io.github.xiaotang.novartc.server.social.SocialPolicy.unavailable;
import static io.github.xiaotang.novartc.server.social.constants.SocialMediaConstants.MAX_POST_IMAGES;
import static io.github.xiaotang.novartc.server.social.constants.SocialValues.*;
import static io.github.xiaotang.novartc.server.social.constants.SocialWriteConstants.*;

/**
 * 变更在同一数据库事务内落库。锁顺序：作者幂等锁（创建时）、原帖、评论或媒体。
 */
@Service
@RequiredArgsConstructor
@Transactional(isolation = Isolation.READ_COMMITTED)
public class SocialWriter {
    private final SocialWriteMapper writeMapper;
    private final SocialPolicy policy;
    private final SocialGuard guard;
    private final SocialModeration moderation;
    private final SocialMediaService media;
    private final SocialNotices notices;
    private final SocialFanout fanout;
    private final SocialEvents events;
    private final SocialRelationChanges relations;

    public record Publish(String clientRequestId, String body, List<String> mediaIds, String visibility) {
    }

    public record Comment(String clientRequestId, String postId, String rootId, String body) {
    }

    public record Published(String postId, String status, Long publishedAt) {
    }

    public record Commented(String commentId, String status) {
    }

    public record Post(String author, String visibility, String status, int version) {
    }

    public record Prior(String id, String hash, String status, LocalDateTime publishedAt) {
    }

    public record Authors(String writer, String parent) {
    }

    private static Long millis(LocalDateTime utc) {
        return utc == null ? null : utc.toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    private static String validate(String value, int limit) {
        String body = Objects.requireNonNullElse(value, EMPTY).strip();
        if (body.codePointCount(0, body.length()) > limit) throw new ApplicationException(TOO_LONG);
        return body;
    }

    private static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance(DIGEST_ALGORITHM).digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private Prior prior(String author, String key, boolean comment, String hash) {
        if (key == null || !REQUEST_PATTERN.matcher(key).matches()) throw new ApplicationException(BAD_REQUEST_ID);
        // 锁住已有用户行，避免两个并发首发请求都看到空的幂等记录。
        if (writeMapper.lockAuthor(author) == null) throw unavailable();
        RequestKey request = new RequestKey(author, key);
        Prior previous = comment ? writeMapper.priorComment(request) : writeMapper.priorPost(request);
        if (previous != null && !hash.equals(previous.hash))
            throw new ApplicationException(HttpStatus.CONFLICT.value(), REQUEST_CONFLICT);
        return previous;
    }

    public Published publish(String viewer, Publish input) {
        policy.requireWriter(viewer);
        String body = validate(input.body, MAX_POST_LENGTH);
        String visibility = input.visibility == null ? FRIENDS : input.visibility;
        if (!FRIENDS.equals(visibility) && !SELF.equals(visibility)) throw new ApplicationException(BAD_VISIBILITY);
        List<String> ids = input.mediaIds == null ? List.of() : input.mediaIds;
        if (ids.size() > MAX_POST_IMAGES || (ids.isEmpty() && body.isBlank()))
            throw new ApplicationException(BAD_CONTENT);
        String hash = digest(DIGEST_FORMAT.formatted(visibility, ids.stream().map(SocialPage::id).toList(), body));
        Prior previous = prior(viewer, input.clientRequestId, false, hash);
        if (previous != null) return new Published(previous.id, previous.status, millis(previous.publishedAt));
        boolean pending = moderation.needsReview(body);
        String status = pending ? PENDING : PUBLISHED;
        String id = StringUtil.uuid32();
        writeMapper.createPost(new NewPost(id, viewer, body, visibility, status, input.clientRequestId, hash));
        media.bind(viewer, id, ids);
        if (pending) {
            moderation.queue(POST, id, viewer);
            events.send(viewer, REFRESH, null);
        } else {
            fanout.refresh(id, FEED);
        }
        Long time = pending ? null : millis(writeMapper.publishedTime(id));
        return new Published(id, status, time);
    }

    private Post lock(String id) {
        Post post = writeMapper.lockPost(id);
        if (post == null) throw unavailable();
        return post;
    }

    private Post interactive(String viewer, String id) {
        guard.interaction(viewer, id);
        Post post = lock(id);
        policy.requireReadable(viewer, id);
        if (!FRIENDS.equals(post.visibility)) throw unavailable();
        return post;
    }

    public void delete(String viewer, String id) {
        Post post = lock(id);
        if (!viewer.equals(post.author)) throw unavailable();
        if (PUBLISHED.equals(post.status)) fanout.refresh(id, INVALIDATE);
        else events.send(viewer, INVALIDATE, null);
        writeMapper.deletePost(id);
        invalidate(id);
    }

    private void invalidate(String postId) {
        writeMapper.invalidateNotices(postId);
    }

    public void changeVisibility(String viewer, String id, String visibility, Integer version) {
        if (!SELF.equals(visibility) && !FRIENDS.equals(visibility)) throw new ApplicationException(BAD_VISIBILITY);
        Post post = lock(id);
        if (!viewer.equals(post.author) || !PUBLISHED.equals(post.status)) throw unavailable();
        if (!Objects.equals(version, post.version))
            throw new ApplicationException(HttpStatus.CONFLICT.value(), VERSION_CONFLICT);
        if (visibility.equals(post.visibility)) return;
        // 撤权按旧受众发送，恢复分享按新受众发送。历史通知由读取时的权限过滤。
        if (SELF.equals(visibility)) fanout.refresh(id, INVALIDATE);
        else policy.requireWriter(viewer);
        writeMapper.updateVisibility(new VisibilityChange(id, visibility));
        if (FRIENDS.equals(visibility)) fanout.refresh(id, FEED);
    }

    public void like(String viewer, String id, Boolean liked) {
        if (liked == null) throw new ApplicationException(LIKE_REQUIRED);
        if (liked) policy.requireInteraction(viewer);
        Post post = interactive(viewer, id);
        String key = LIKE_KEY_FORMAT.formatted(id, viewer);
        Reaction reaction = new Reaction(id, viewer);
        if (liked) {
            if (writeMapper.liked(reaction)) return;
            writeMapper.setLike(new NewLike(StringUtil.uuid32(), id, viewer));
            notices.add(post.author, viewer, LIKE, id, null, key, null);
        } else {
            if (writeMapper.cancelLike(reaction) == 0) return;
            writeMapper.invalidateLike(new NoticeKey(post.author, key));
            events.send(post.author, READ, null);
        }
        fanout.interaction(id, viewer, null, REFRESH);
    }

    public Commented comment(String viewer, Comment input) {
        policy.requireInteraction(viewer);
        String postId = SocialPage.id(input.postId);
        String text = validate(input.body, MAX_COMMENT_LENGTH);
        if (text.isBlank()) throw new ApplicationException(COMMENT_REQUIRED);
        String rootId = input.rootId == null || input.rootId.isBlank() ? null : SocialPage.id(input.rootId);
        String hash = digest(DIGEST_FORMAT.formatted(postId, rootId, text));
        Prior previous = prior(viewer, input.clientRequestId, true, hash);
        interactive(viewer, postId);
        if (previous != null) return new Commented(previous.id, previous.status);
        if (rootId != null) {
            policy.requireComment(viewer, rootId);
            if (writeMapper.lockRoot(new ThreadKey(postId, rootId)) == null) throw unavailable();
        }
        boolean pending = moderation.needsReview(text);
        String state = pending ? PENDING : PUBLISHED;
        String id = StringUtil.uuid32();
        writeMapper.createComment(new NewComment(id, postId, viewer, rootId, text, state, input.clientRequestId, hash));
        if (pending) moderation.queue(COMMENT, id, viewer);
        else notices.comment(id);
        return new Commented(id, state);
    }

    public void deleteComment(String viewer, String id) {
        String postId = writeMapper.commentPost(id);
        if (postId == null) throw unavailable();
        Post post = lock(postId);
        policy.requireComment(viewer, id);
        ThreadKey thread = new ThreadKey(postId, id);
        Authors authors = writeMapper.commentAuthors(thread);
        if (authors == null || !(viewer.equals(authors.writer) || viewer.equals(post.author))) throw unavailable();
        writeMapper.deleteComments(thread);
        writeMapper.invalidateComments(thread);
        fanout.interaction(postId, authors.writer, authors.parent, INVALIDATE);
    }

    public void preference(String viewer, String target, String kind, Boolean enabled) {
        if (target == null || target.isBlank() || viewer.equalsIgnoreCase(target) || enabled == null)
            throw unavailable();
        if (!MUTE.equals(kind) && !BLOCK.equals(kind)) throw new ApplicationException(BAD_PREFERENCE);
        boolean block = BLOCK.equals(kind);
        if (enabled) {
            if (!policy.canSeeProfile(viewer, target) || !target.equals(writeMapper.targetUser(target)))
                throw unavailable();
            writeMapper.enablePreference(new NewPreference(StringUtil.uuid32(), viewer, target, block));
        } else if (writeMapper.disablePreference(new Preference(viewer, target, block)) == 0) return;
        if (block) relations.changed(viewer, target);
        else events.send(viewer, INVALIDATE, null);
    }
}
