package io.github.xiaotang.novartc.server.social;

import io.github.xiaotang.novartc.common.exception.ApplicationException;
import lombok.RequiredArgsConstructor;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static io.github.xiaotang.novartc.server.social.SocialPolicy.unavailable;
import static io.github.xiaotang.novartc.server.social.constants.SocialMediaConstants.MAX_POST_IMAGES;
import static io.github.xiaotang.novartc.server.social.constants.SocialValues.*;
import static io.github.xiaotang.novartc.server.social.constants.SocialWriteConstants.*;

/** 变更在同一数据库事务内落库。锁顺序：作者幂等锁（创建时）、原帖、评论或媒体。 */
@Service
@RequiredArgsConstructor
@Transactional(isolation = Isolation.READ_COMMITTED)
public class SocialWriter {
    private final SqlSessionTemplate db;
    private final SocialPolicy policy;
    private final SocialGuard guard;
    private final SocialModeration moderation;
    private final SocialMediaService media;
    private final SocialNotices notices;
    private final SocialFanout fanout;
    private final SocialEvents events;

    public record Publish(String clientRequestId, String body, List<String> mediaIds, String visibility) {}
    public record Comment(String clientRequestId, String postId, String rootId, String body) {}
    public record Published(String postId, String status, Long publishedAt) {}
    public record Commented(String commentId, String status) {}
    public record Post(String author, String visibility, String status, int version) {}
    public record Prior(long id, String hash, String status, LocalDateTime publishedAt) {}
    public record Authors(String writer, String parent) {}
    private record RequestKey(String author, String requestId) {}
    private record Reaction(long postId, String viewer) {}
    private record NoticeKey(String recipient, String key) {}
    private record ThreadKey(long postId, long commentId) {}
    private record Preference(String viewer, String target, boolean block) {}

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
        if (db.selectOne(LOCK_AUTHOR, author) == null) throw unavailable();
        Prior previous = db.selectOne(comment ? PRIOR_COMMENT : PRIOR_POST, new RequestKey(author, key));
        if (previous != null && !hash.equals(previous.hash)) throw new ApplicationException(HttpStatus.CONFLICT.value(), REQUEST_CONFLICT);
        return previous;
    }

    private long create(String statement, Map<String, Object> values) {
        // 通过 MyBatis 的 useGeneratedKeys 取本次 INSERT 的主键，不再依赖连接级 LAST_INSERT_ID。
        db.insert(statement, values);
        return ((Number) values.get(ID)).longValue();
    }

    public Published publish(String viewer, Publish input) {
        policy.requireWriter(viewer);
        String body = validate(input.body, MAX_POST_LENGTH);
        String visibility = input.visibility == null ? FRIENDS : input.visibility;
        if (!FRIENDS.equals(visibility) && !SELF.equals(visibility)) throw new ApplicationException(BAD_VISIBILITY);
        List<String> ids = input.mediaIds == null ? List.of() : input.mediaIds;
        if (ids.size() > MAX_POST_IMAGES || (ids.isEmpty() && body.isBlank())) throw new ApplicationException(BAD_CONTENT);
        String hash = digest(DIGEST_FORMAT.formatted(visibility, ids.stream().map(SocialPage::id).toList(), body));
        Prior previous = prior(viewer, input.clientRequestId, false, hash);
        if (previous != null) return new Published(Long.toString(previous.id), previous.status, millis(previous.publishedAt));
        boolean pending = moderation.needsReview(body);
        String status = pending ? PENDING : PUBLISHED;
        long id = create(CREATE_POST, new HashMap<>(Map.of(AUTHOR, viewer, BODY, body, VISIBILITY, visibility,
                STATUS, status, REQUEST_ID, input.clientRequestId, HASH, hash)));
        media.bind(viewer, id, ids);
        if (pending) {
            moderation.queue(POST, id, viewer);
            events.send(viewer, REFRESH, null);
        } else {
            fanout.refresh(id, FEED);
        }
        Long time = pending ? null : millis(db.selectOne(PUBLISHED_TIME, id));
        return new Published(Long.toString(id), status, time);
    }

    private Post lock(long id) {
        Post post = db.selectOne(LOCK_POST, id);
        if (post == null) throw unavailable();
        return post;
    }

    private Post interactive(String viewer, long id) {
        guard.interaction(viewer, id);
        Post post = lock(id);
        policy.requireReadable(viewer, id);
        if (!FRIENDS.equals(post.visibility)) throw unavailable();
        return post;
    }

    public void delete(String viewer, long id) {
        Post post = lock(id);
        if (!viewer.equals(post.author)) throw unavailable();
        if (PUBLISHED.equals(post.status)) fanout.refresh(id, INVALIDATE);
        else events.send(viewer, INVALIDATE, null);
        db.update(DELETE_POST, id);
        invalidate(id);
    }

    private void invalidate(long postId) {
        db.update(INVALIDATE_NOTICES, postId);
    }

    public void narrow(String viewer, long id, String visibility, Integer version) {
        Post post = lock(id);
        if (!viewer.equals(post.author) || !PUBLISHED.equals(post.status)) throw unavailable();
        if (!Objects.equals(version, post.version)) throw new ApplicationException(HttpStatus.CONFLICT.value(), VERSION_CONFLICT);
        if (!SELF.equals(visibility) || !FRIENDS.equals(post.visibility)) throw new ApplicationException(NARROW_ONLY);
        fanout.refresh(id, INVALIDATE);
        db.update(NARROW, id);
        invalidate(id);
    }

    public void like(String viewer, long id, Boolean liked) {
        if (liked == null) throw new ApplicationException(LIKE_REQUIRED);
        if (liked) policy.requireInteraction(viewer);
        Post post = interactive(viewer, id);
        String key = LIKE_KEY_FORMAT.formatted(id, viewer);
        Reaction reaction = new Reaction(id, viewer);
        if (liked) {
            if (Boolean.TRUE.equals(db.selectOne(LIKED, reaction))) return;
            db.insert(SET_LIKE, reaction);
            notices.add(post.author, viewer, LIKE, id, null, key, null);
        } else {
            if (db.update(CANCEL_LIKE, reaction) == 0) return;
            db.update(INVALIDATE_LIKE, new NoticeKey(post.author, key));
            events.send(post.author, READ, null);
        }
        fanout.interaction(id, viewer, null, REFRESH);
    }

    public Commented comment(String viewer, Comment input) {
        policy.requireInteraction(viewer);
        long postId = SocialPage.id(input.postId);
        String text = validate(input.body, MAX_COMMENT_LENGTH);
        if (text.isBlank()) throw new ApplicationException(COMMENT_REQUIRED);
        Long rootId = input.rootId == null || input.rootId.isBlank() ? null : SocialPage.id(input.rootId);
        String hash = digest(DIGEST_FORMAT.formatted(postId, rootId, text));
        Prior previous = prior(viewer, input.clientRequestId, true, hash);
        interactive(viewer, postId);
        if (previous != null) return new Commented(Long.toString(previous.id), previous.status);
        if (rootId != null) {
            policy.requireComment(viewer, rootId);
            if (db.selectOne(LOCK_ROOT, new ThreadKey(postId, rootId)) == null) throw unavailable();
        }
        boolean pending = moderation.needsReview(text);
        String state = pending ? PENDING : PUBLISHED;
        var values = new HashMap<String, Object>(Map.of(POST_ID, postId, AUTHOR, viewer, BODY, text, STATUS, state,
                REQUEST_ID, input.clientRequestId, HASH, hash));
        values.put(ROOT_ID, rootId);
        long id = create(CREATE_COMMENT, values);
        if (pending) moderation.queue(COMMENT, id, viewer);
        else notices.comment(id);
        return new Commented(Long.toString(id), state);
    }

    public void deleteComment(String viewer, long id) {
        Long postId = db.selectOne(COMMENT_POST, id);
        if (postId == null) throw unavailable();
        Post post = lock(postId);
        policy.requireComment(viewer, id);
        ThreadKey thread = new ThreadKey(postId, id);
        Authors authors = db.selectOne(COMMENT_AUTHORS, thread);
        if (authors == null || !(viewer.equals(authors.writer) || viewer.equals(post.author))) throw unavailable();
        db.update(DELETE_COMMENTS, thread);
        db.update(INVALIDATE_COMMENTS, thread);
        fanout.interaction(postId, authors.writer, authors.parent, INVALIDATE);
    }

    public void preference(String viewer, String target, String kind, Boolean enabled) {
        if (target == null || target.isBlank() || viewer.equalsIgnoreCase(target) || enabled == null) throw unavailable();
        if (!MUTE.equals(kind) && !BLOCK.equals(kind)) throw new ApplicationException(BAD_PREFERENCE);
        Preference preference = new Preference(viewer, target, BLOCK.equals(kind));
        if (enabled) {
            if (!policy.canSeeProfile(viewer, target) || !target.equals(db.selectOne(TARGET_USER, target))) throw unavailable();
            db.insert(ENABLE_PREFERENCE, preference);
        } else if (db.update(DISABLE_PREFERENCE, preference) == 0) return;
        events.send(viewer, INVALIDATE, null);
        if (preference.block) events.send(target, INVALIDATE, null);
    }
}
