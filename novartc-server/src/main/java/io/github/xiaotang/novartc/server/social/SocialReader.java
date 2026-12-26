package io.github.xiaotang.novartc.server.social;

import io.github.xiaotang.novartc.common.exception.ApplicationException;
import io.github.xiaotang.novartc.server.mapper.SocialTimelineMapper;
import io.github.xiaotang.novartc.server.util.MinioUrlResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;
import java.util.function.Function;

import static io.github.xiaotang.novartc.server.social.SocialPage.*;
import static io.github.xiaotang.novartc.server.social.SocialPolicy.unavailable;
import static io.github.xiaotang.novartc.server.social.constants.SocialTimelineConstants.*;
import static io.github.xiaotang.novartc.server.social.constants.SocialValues.*;

/**
 * 先对候选动态分页，再批量加载经可见性过滤的媒体和互动，避免逐帖查询。
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class SocialReader {
    private final SocialTimelineMapper timeline;
    private final SocialPage pages;
    private final SocialPolicy policy;
    private final MinioUrlResolver urls;

    public record Person(String id, String name, String avatar) {
    }

    public record Comment(String id, Person author, String text, String rootId, String replyTo, long createdAt) {
    }

    public record Media(String id, int width, int height) {
    }

    public record Preference(Person user, boolean muted, boolean blocked) {
    }

    public record Card(String id, Person author, String body, String status, String visibility, int version,
                       long createdAt, Long publishedAt, List<Media> media, boolean likedByMe, long visibleLikeCount,
                       List<Person> likes, long visibleCommentCount, List<Comment> commentPreview) {
    }

    // 查询投影按 XML 列顺序构造；未发布动态只返回状态，不加载互动和媒体。
    public record FeedQuery(String viewer, String owner, boolean mine, LocalDateTime ts, String edge, int take) {
    }

    public record Row(String id, String uid, String username, String avatar, String body, String status,
                      String visibility,
                      int version, LocalDateTime createdAt, LocalDateTime publishedAt) {
    }

    public record MediaRow(String postId, String id, int width, int height) {
    }

    public record LikePreview(String postId, String uid, String username, String avatar, long total, boolean mine) {
    }

    public record LikeRow(String id, String uid, String username, String avatar, LocalDateTime createdAt) {
    }

    public record PreferenceRow(String id, String uid, String username, String avatar, boolean muted, boolean blocked,
                                LocalDateTime updatedAt) {
    }

    public record CommentRow(String id, String uid, String username, String avatar, String body, String rootId,
                             String replyTo, LocalDateTime createdAt, String postId, long total) {
    }

    private static long millis(LocalDateTime time) {
        return time.toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    Person person(String uid, String username, String avatar) {
        return uid == null ? null : new Person(uid, username, urls.resolve(avatar));
    }

    private Comment comment(CommentRow row) {
        return new Comment(row.id, person(row.uid, row.username, row.avatar), row.body,
                row.rootId, row.replyTo, millis(row.createdAt));
    }

    public Page<Card> feed(String viewer, String scene, String profile, String cursor, int limit) {
        boolean personal = PROFILE.equals(scene);
        if (!personal && !FRIENDS.equals(scene)) throw new ApplicationException(SCENE_DISABLED);
        if (personal && !policy.canSeeProfile(viewer, profile)) throw unavailable();
        boolean mine = personal && viewer.equals(profile);
        String scope = viewer + FEED_SCOPE + scene + KEY_SEPARATOR + (personal ? profile : EMPTY);
        Boundary edge = pages.parse(scope, cursor);
        List<Row> rows = timeline.feed(new FeedQuery(viewer, personal ? profile : null, mine, edge.timestamp(), edge.id(), limit + 1));
        Page<Row> page = pages.finish(scope, rows, limit, r -> new Boundary(millis(mine ? r.createdAt : r.publishedAt), r.id));
        return new Page<>(hydrate(viewer, page.items()), page.nextCursor(), page.hasMore());
    }

    public Card detail(String viewer, String postId) {
        Row row = timeline.detail(viewer, postId);
        if (row == null) throw unavailable();
        return hydrate(viewer, List.of(row)).getFirst();
    }

    private List<Card> hydrate(String viewer, List<Row> rows) {
        List<String> ids = rows.stream().filter(r -> PUBLISHED.equals(r.status)).map(Row::id).toList();
        Map<String, List<Media>> media = new HashMap<>();
        Map<String, List<Person>> likes = new HashMap<>();
        Map<String, List<Comment>> comments = new HashMap<>();
        Map<String, Long> counts = new HashMap<>(), totals = new HashMap<>();
        Set<String> liked = new HashSet<>();
        if (!ids.isEmpty()) {
            for (var m : timeline.media(ids)) {
                media.computeIfAbsent(m.postId, k -> new ArrayList<>()).add(new Media(m.id, m.width, m.height));
            }
            for (var l : timeline.likePreview(viewer, ids)) {
                likes.computeIfAbsent(l.postId, k -> new ArrayList<>()).add(person(l.uid, l.username, l.avatar));
                counts.put(l.postId, l.total);
                if (l.mine) liked.add(l.postId);
            }
            for (var c : timeline.commentPreview(viewer, ids)) {
                comments.computeIfAbsent(c.postId, k -> new ArrayList<>()).add(comment(c));
                totals.put(c.postId, c.total);
            }
        }
        return rows.stream().map(r -> new Card(r.id, person(r.uid, r.username, r.avatar), r.body,
                r.status, r.visibility, r.version, millis(r.createdAt), r.publishedAt == null ? null : millis(r.publishedAt),
                media.getOrDefault(r.id, List.of()), liked.contains(r.id), counts.getOrDefault(r.id, 0L),
                likes.getOrDefault(r.id, List.of()), totals.getOrDefault(r.id, 0L), comments.getOrDefault(r.id, List.of()))).toList();
    }

    public Page<Comment> comments(String viewer, String postId, String root, String cursor, int limit) {
        policy.requireReadable(viewer, postId);
        String scope = viewer + COMMENTS_SCOPE + postId + KEY_SEPARATOR + root;
        String parent = root == null || root.isBlank() ? null : id(root);
        Boundary edge = pages.parse(scope, cursor);
        List<CommentRow> rows = timeline.comments(viewer, postId, parent, edge.timestamp(), edge.id(), limit + 1);
        return indexed(scope, rows, limit, r -> new Boundary(millis(r.createdAt), r.id), this::comment);
    }

    public Page<Person> likes(String viewer, String postId, String cursor, int limit) {
        policy.requireReadable(viewer, postId);
        String scope = viewer + LIKES_SCOPE + postId;
        Boundary edge = pages.parse(scope, cursor);
        List<LikeRow> rows = timeline.likes(viewer, postId, edge.timestamp(), edge.id(), limit + 1);
        return indexed(scope, rows, limit, r -> new Boundary(millis(r.createdAt), r.id),
                r -> person(r.uid, r.username, r.avatar));
    }

    public Page<Preference> preferences(String viewer, String cursor, int limit) {
        String scope = viewer + PREFERENCES_SCOPE;
        Boundary edge = pages.parse(scope, cursor);
        List<PreferenceRow> rows = timeline.preferences(viewer, edge.timestamp(), edge.id(), limit + 1);
        return indexed(scope, rows, limit, r -> new Boundary(millis(r.updatedAt), r.id),
                r -> new Preference(person(r.uid, r.username, r.avatar), r.muted, r.blocked));
    }

    private <R, T> Page<T> indexed(String scope, List<R> rows, int limit, Function<R, Boundary> key, Function<R, T> convert) {
        var page = pages.finish(scope, rows, limit, key);
        return new Page<>(page.items().stream().map(convert).toList(), page.nextCursor(), page.hasMore());
    }

    public String latest(String viewer) {
        String latest = timeline.latest(viewer);
        return latest == null ? EMPTY : latest;
    }
}
