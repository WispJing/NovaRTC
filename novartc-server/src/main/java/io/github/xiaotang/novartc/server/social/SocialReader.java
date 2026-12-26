package io.github.xiaotang.novartc.server.social;

import io.github.xiaotang.novartc.common.exception.ApplicationException;
import io.github.xiaotang.novartc.server.util.MinioUrlResolver;
import lombok.RequiredArgsConstructor;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;
import java.util.function.Function;
import java.util.function.ToLongFunction;

import static io.github.xiaotang.novartc.server.social.SocialPage.*;
import static io.github.xiaotang.novartc.server.social.SocialPolicy.unavailable;
import static io.github.xiaotang.novartc.server.social.constants.SocialTimelineConstants.*;
import static io.github.xiaotang.novartc.server.social.constants.SocialValues.*;

/** 先对候选动态分页，再批量加载经可见性过滤的媒体和互动，避免逐帖查询。 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class SocialReader {
    private final SqlSessionTemplate db;
    private final SocialPage pages;
    private final SocialPolicy policy;
    private final MinioUrlResolver urls;

    public record Person(String id, String name, String avatar) {}
    public record Comment(String id, Person author, String text, String rootId, String replyTo, long createdAt) {}
    public record Media(String id, int width, int height) {}
    public record Preference(Person user, boolean muted, boolean blocked) {}
    public record Card(String id, Person author, String body, String status, String visibility, int version,
                       long createdAt, Long publishedAt, List<Media> media, boolean likedByMe, long visibleLikeCount,
                       List<Person> likes, long visibleCommentCount, List<Comment> commentPreview) {}

    // 查询投影按 XML 列顺序构造；未发布动态只返回状态，不加载互动和媒体。
    record FeedQuery(String viewer, String owner, boolean mine, LocalDateTime ts, long edge, int take) {}
    record Row(long id, String uid, String username, String avatar, String body, String status, String visibility,
               int version, LocalDateTime createdAt, LocalDateTime publishedAt) {}
    record MediaRow(long postId, String id, int width, int height) {}
    record LikePreview(long postId, String uid, String username, String avatar, long total, boolean mine) {}
    record LikeRow(long id, String uid, String username, String avatar) {}
    record PreferenceRow(long id, String uid, String username, String avatar, boolean muted, boolean blocked) {}
    record CommentRow(long id, String uid, String username, String avatar, String body, String rootId,
                      String replyTo, LocalDateTime createdAt, long postId, long total) {}

    private static long millis(LocalDateTime time) {
        return time.toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    Person person(String uid, String username, String avatar) {
        return uid == null ? null : new Person(uid, username, urls.resolve(avatar));
    }

    private Comment comment(CommentRow row) {
        return new Comment(Long.toString(row.id), person(row.uid, row.username, row.avatar), row.body,
                row.rootId, row.replyTo, millis(row.createdAt));
    }

    public Page<Card> feed(String viewer, String scene, String profile, String cursor, int limit) {
        boolean personal = PROFILE.equals(scene);
        if (!personal && !FRIENDS.equals(scene)) throw new ApplicationException(SCENE_DISABLED);
        if (personal && !policy.canSeeProfile(viewer, profile)) throw unavailable();
        boolean mine = personal && viewer.equals(profile);
        String scope = viewer + FEED_SCOPE + scene + KEY_SEPARATOR + (personal ? profile : EMPTY);
        Boundary edge = pages.parse(scope, cursor);
        var ts = LocalDateTime.ofInstant(Instant.ofEpochMilli(edge.time()), ZoneOffset.UTC);
        List<Row> rows = db.selectList(QUERY_FEED, new FeedQuery(viewer, personal ? profile : null, mine, ts, edge.id(), limit + 1));
        Page<Row> page = pages.finish(scope, rows, limit, r -> new Boundary(millis(mine ? r.createdAt : r.publishedAt), r.id));
        return new Page<>(hydrate(viewer, page.items()), page.nextCursor(), page.hasMore());
    }

    public Card detail(String viewer, long postId) {
        Row row = db.selectOne(QUERY_DETAIL, Map.of(VIEWER, viewer, ID, postId));
        if (row == null) throw unavailable();
        return hydrate(viewer, List.of(row)).getFirst();
    }

    private List<Card> hydrate(String viewer, List<Row> rows) {
        List<Long> ids = rows.stream().filter(r -> PUBLISHED.equals(r.status)).map(Row::id).toList();
        Map<Long, List<Media>> media = new HashMap<>();
        Map<Long, List<Person>> likes = new HashMap<>();
        Map<Long, List<Comment>> comments = new HashMap<>();
        Map<Long, Long> counts = new HashMap<>(), totals = new HashMap<>();
        Set<Long> liked = new HashSet<>();
        if (!ids.isEmpty()) {
            var params = Map.of(VIEWER, viewer, IDS, ids);
            for (var m : db.<MediaRow>selectList(QUERY_MEDIA, params)) {
                media.computeIfAbsent(m.postId, k -> new ArrayList<>()).add(new Media(m.id, m.width, m.height));
            }
            for (var l : db.<LikePreview>selectList(LIKE_PREVIEW, params)) {
                likes.computeIfAbsent(l.postId, k -> new ArrayList<>()).add(person(l.uid, l.username, l.avatar));
                counts.put(l.postId, l.total);
                if (l.mine) liked.add(l.postId);
            }
            for (var c : db.<CommentRow>selectList(COMMENT_PREVIEW, params)) {
                comments.computeIfAbsent(c.postId, k -> new ArrayList<>()).add(comment(c));
                totals.put(c.postId, c.total);
            }
        }
        return rows.stream().map(r -> new Card(Long.toString(r.id), person(r.uid, r.username, r.avatar), r.body,
                r.status, r.visibility, r.version, millis(r.createdAt), r.publishedAt == null ? null : millis(r.publishedAt),
                media.getOrDefault(r.id, List.of()), liked.contains(r.id), counts.getOrDefault(r.id, 0L),
                likes.getOrDefault(r.id, List.of()), totals.getOrDefault(r.id, 0L), comments.getOrDefault(r.id, List.of()))).toList();
    }

    public Page<Comment> comments(String viewer, long postId, String root, String cursor, int limit) {
        policy.requireReadable(viewer, postId);
        String scope = viewer + COMMENTS_SCOPE + postId + KEY_SEPARATOR + root;
        long parent = root == null || root.isBlank() ? 0 : id(root);
        List<CommentRow> rows = db.selectList(QUERY_COMMENTS, Map.of(VIEWER, viewer, POST_ID, postId,
                PARENT, parent, EDGE, pages.parse(scope, cursor).id(), TAKE, limit + 1));
        return indexed(scope, rows, limit, CommentRow::id, this::comment);
    }

    public Page<Person> likes(String viewer, long postId, String cursor, int limit) {
        policy.requireReadable(viewer, postId);
        String scope = viewer + LIKES_SCOPE + postId;
        List<LikeRow> rows = db.selectList(QUERY_LIKES, Map.of(VIEWER, viewer, POST_ID, postId,
                EDGE, pages.parse(scope, cursor).id(), TAKE, limit + 1));
        return indexed(scope, rows, limit, LikeRow::id, r -> person(r.uid, r.username, r.avatar));
    }

    public Page<Preference> preferences(String viewer, String cursor, int limit) {
        String scope = viewer + PREFERENCES_SCOPE;
        List<PreferenceRow> rows = db.selectList(QUERY_PREFERENCES, Map.of(VIEWER, viewer,
                EDGE, pages.parse(scope, cursor).id(), TAKE, limit + 1));
        return indexed(scope, rows, limit, PreferenceRow::id,
                r -> new Preference(person(r.uid, r.username, r.avatar), r.muted, r.blocked));
    }

    private <R, T> Page<T> indexed(String scope, List<R> rows, int limit, ToLongFunction<R> key, Function<R, T> convert) {
        var page = pages.finish(scope, rows, limit, entry -> new Boundary(0, key.applyAsLong(entry)));
        return new Page<>(page.items().stream().map(convert).toList(), page.nextCursor(), page.hasMore());
    }

    public String latest(String viewer) {
        String latest = db.selectOne(QUERY_LATEST, Map.of(VIEWER, viewer));
        return latest == null ? EMPTY : latest;
    }
}
