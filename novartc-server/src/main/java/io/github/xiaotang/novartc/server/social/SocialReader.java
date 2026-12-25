package io.github.xiaotang.novartc.server.social;

import io.github.xiaotang.novartc.common.exception.ApplicationException;
import io.github.xiaotang.novartc.server.util.MinioUrlResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;

import static io.github.xiaotang.novartc.server.social.SocialPolicy.*;
import static io.github.xiaotang.novartc.server.social.SocialPage.*;

/** 先对候选动态分页，再批量加载经可见性过滤的媒体和互动，避免逐帖查询。 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class SocialReader {
    private final NamedParameterJdbcTemplate db;
    private final SocialPage pages;
    private final SocialPolicy policy;
    private final MinioUrlResolver urls;

    public record Person(String id, String name, String avatar) {}
    public record Comment(String id, Person author, String text, String rootId, String replyTo, long createdAt) {}
    public record Media(String id, int width, int height) {}
    public record Preference(Person user, boolean muted, boolean blocked) {}
    private record Indexed<T>(long id, T item) {}
    private record Row(long id, Person author, String body, String status, String visibility, int version,
                       long createdAt, Long publishedAt) {}
    public record Card(String id, Person author, String body, String status, String visibility, int version,
                       long createdAt, Long publishedAt, List<Media> media, boolean likedByMe, long visibleLikeCount,
                       List<Person> likes, long visibleCommentCount, List<Comment> commentPreview) {}

    static final String PERSON = "u.id AS uid,u.username,u.avatar_url";
    private static final String COLUMNS = "SELECT p.id,p.body,p.status,p.visibility,p.version,p.created_at,p.published_at," + PERSON
            + " FROM im_post p JOIN im_user u ON u.id=p.author_id AND u.is_deleted=0 WHERE ";
    private static final String LIKES = " FROM im_post_like l JOIN im_post p ON p.id=l.post_id JOIN im_user u ON u.id=l.user_id "
            + " WHERE l.active=1 AND " + READ + " AND " + actor("l.user_id");
    private static final String COMMENTS = "SELECT c.id,c.body,c.root_id,c.created_at,c.post_id,ru.username AS reply_to," + PERSON
            + COMMENT_FROM + " JOIN im_user u ON u.id=c.author_id LEFT JOIN im_user ru ON ru.id=r.author_id WHERE " + READ + " AND " + COMMENT;

    static long millis(ResultSet rs, String field) throws SQLException {
        return rs.getObject(field, LocalDateTime.class).toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    Person person(ResultSet rs) throws SQLException {
        String userId = rs.getString("uid");
        return userId == null ? null : new Person(userId, rs.getString("username"), urls.resolve(rs.getString("avatar_url")));
    }

    private Row row(ResultSet rs, int ignored) throws SQLException {
        String status = rs.getString("status");
        return new Row(rs.getLong("id"), person(rs), "PUBLISHED".equals(status) ? rs.getString("body") : "",
                status, rs.getString("visibility"), rs.getInt("version"), millis(rs, "created_at"),
                rs.getObject("published_at") == null ? null : millis(rs, "published_at"));
    }

    private Comment comment(ResultSet rs) throws SQLException {
        return new Comment(rs.getString("id"), person(rs), rs.getString("body"), rs.getString("root_id"),
                rs.getString("reply_to"), millis(rs, "created_at"));
    }

    public Page<Card> feed(String viewer, String scene, String profile, String cursor, int limit) {
        boolean personal = "PROFILE".equals(scene);
        if (!personal && !"FRIENDS".equals(scene)) throw new ApplicationException("该栏目尚未开放");
        if (personal && !policy.canSeeProfile(viewer, profile)) throw unavailable();
        boolean mine = personal && viewer.equals(profile);
        String scope = viewer + ":feed:" + scene + ":" + (personal ? profile : "");
        Boundary edge = pages.parse(scope, cursor);
        String time = mine ? "p.created_at" : "p.published_at";
        String predicate = personal ? "p.author_id=:owner AND " + (mine ? "p.status<>'DELETED'" : READ) : FEED;
        var args = Map.of("v", viewer, "owner", personal ? profile : viewer, "edge", edge.id(),
                "ts", LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(edge.time()), ZoneOffset.UTC), "take", limit + 1);
        List<Row> rows = db.query(COLUMNS + predicate + " AND (" + time + ",p.id)<(:ts,:edge) ORDER BY "
                + time + " DESC,p.id DESC LIMIT :take", args, this::row);
        Page<Row> page = pages.finish(scope, rows, limit, r -> new Boundary(mine ? r.createdAt : r.publishedAt, r.id));
        return new Page<>(hydrate(viewer, page.items()), page.nextCursor(), page.hasMore());
    }

    public Card detail(String viewer, long postId) {
        List<Row> rows = db.query(COLUMNS + "p.id=:id AND " + READ, Map.of("v", viewer, "id", postId), this::row);
        if (rows.isEmpty()) throw unavailable();
        return hydrate(viewer, rows).getFirst();
    }

    private List<Card> hydrate(String viewer, List<Row> rows) {
        List<Long> ids = rows.stream().filter(r -> "PUBLISHED".equals(r.status)).map(Row::id).toList();
        Map<Long, List<Media>> media = new HashMap<>();
        Map<Long, List<Person>> likes = new HashMap<>();
        Map<Long, List<Comment>> comments = new HashMap<>();
        Map<Long, Long> counts = new HashMap<>(), totals = new HashMap<>();
        Set<Long> liked = new HashSet<>();
        if (!ids.isEmpty()) {
            var params = Map.of("v", viewer, "ids", ids);
            db.query("SELECT id,post_id,width,height FROM im_post_media WHERE state='BOUND' AND post_id IN (:ids) ORDER BY post_id,position", params, rs -> {
                media.computeIfAbsent(rs.getLong("post_id"), k -> new ArrayList<>()).add(new Media(rs.getString("id"), rs.getInt("width"), rs.getInt("height")));
            });
            db.query("SELECT * FROM (SELECT l.post_id," + PERSON + ",COUNT(*) OVER(PARTITION BY l.post_id) AS total,"
                    + " MAX(l.user_id=:v) OVER(PARTITION BY l.post_id) AS mine,ROW_NUMBER() OVER(PARTITION BY l.post_id ORDER BY l.id DESC) AS rn"
                    + LIKES + " AND l.post_id IN (:ids)) visible WHERE rn<=8 ORDER BY post_id,rn", params, rs -> {
                long postId = rs.getLong("post_id");
                likes.computeIfAbsent(postId, k -> new ArrayList<>()).add(person(rs));
                counts.put(postId, rs.getLong("total"));
                if (rs.getBoolean("mine")) liked.add(postId);
            });
            db.query("SELECT * FROM (SELECT entries.*, COUNT(*) OVER(PARTITION BY post_id) AS total,"
                    + " ROW_NUMBER() OVER(PARTITION BY post_id ORDER BY id DESC) AS rn FROM (" + COMMENTS
                    + " AND c.post_id IN (:ids)) entries) visible WHERE rn<=2 ORDER BY post_id,id", params, rs -> {
                long postId = rs.getLong("post_id");
                comments.computeIfAbsent(postId, k -> new ArrayList<>()).add(comment(rs));
                totals.put(postId, rs.getLong("total"));
            });
        }
        return rows.stream().map(r -> new Card(Long.toString(r.id), r.author, r.body, r.status, r.visibility, r.version,
                r.createdAt, r.publishedAt, media.getOrDefault(r.id, List.of()), liked.contains(r.id), counts.getOrDefault(r.id, 0L),
                likes.getOrDefault(r.id, List.of()), totals.getOrDefault(r.id, 0L), comments.getOrDefault(r.id, List.of()))).toList();
    }

    public Page<Comment> comments(String viewer, long postId, String root, String cursor, int limit) {
        policy.requireReadable(viewer, postId);
        String scope = viewer + ":comments:" + postId + ":" + root;
        long parent = root == null || root.isBlank() ? 0 : id(root);
        var params = Map.of("v", viewer, "post", postId, "parent", parent, "edge", pages.parse(scope, cursor).id(), "take", limit + 1);
        var rows = db.query(COMMENTS + " AND c.post_id=:post AND (:parent=0 OR c.root_id=:parent) AND c.id<:edge ORDER BY c.id DESC LIMIT :take",
                params, (rs, i) -> comment(rs));
        return pages.finish(scope, rows, limit, c -> new Boundary(0, id(c.id)));
    }

    public Page<Person> likes(String viewer, long postId, String cursor, int limit) {
        policy.requireReadable(viewer, postId);
        String scope = viewer + ":likes:" + postId;
        var rows = db.query("SELECT l.id," + PERSON + LIKES + " AND l.post_id=:post AND l.id<:edge ORDER BY l.id DESC LIMIT :take",
                Map.of("v", viewer, "post", postId, "edge", pages.parse(scope, cursor).id(), "take", limit + 1),
                (rs, i) -> new Indexed<>(rs.getLong("id"), person(rs)));
        return indexed(scope, rows, limit);
    }

    public Page<Preference> preferences(String viewer, String cursor, int limit) {
        String scope = viewer + ":preferences";
        var rows = db.query("SELECT b.id,b.muted,b.blocked," + PERSON + " FROM im_social_preference b JOIN im_user u ON u.id=b.target_id "
                + "WHERE b.owner_id=:v AND (b.muted=1 OR b.blocked=1) AND b.id<:edge ORDER BY b.id DESC LIMIT :take",
                Map.of("v", viewer, "edge", pages.parse(scope, cursor).id(), "take", limit + 1),
                (rs, i) -> new Indexed<>(rs.getLong("id"), new Preference(person(rs), rs.getBoolean("muted"), rs.getBoolean("blocked"))));
        return indexed(scope, rows, limit);
    }

    private <T> Page<T> indexed(String scope, List<Indexed<T>> rows, int limit) {
        var page = pages.finish(scope, rows, limit, entry -> new Boundary(0, entry.id));
        return new Page<>(page.items().stream().map(Indexed::item).toList(), page.nextCursor(), page.hasMore());
    }

    public String latest(String viewer) {
        return db.query("SELECT p.id FROM im_post p WHERE p.author_id<>:v AND " + FEED
                + " ORDER BY p.published_at DESC,p.id DESC LIMIT 1", Map.of("v", viewer), (rs, i) -> rs.getString(1)).stream().findFirst().orElse("");
    }
}
