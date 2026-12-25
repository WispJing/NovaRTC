package io.github.xiaotang.novartc.server.social;

import io.github.xiaotang.novartc.common.exception.ApplicationException;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.Map;

/** P1 的可见性谓词。仅使用固定 SQL 别名，客户端参数一律绑定。 */
@Service
@RequiredArgsConstructor
public class SocialPolicy {
    private final NamedParameterJdbcTemplate db;
    private final SocialModeration moderation;
    @Value("${novartc.social.enabled:false}") private boolean enabled;
    @Value("${novartc.social.allow-users:}") private String allowUsers;
    @Value("${novartc.social.publish:true}") private boolean publish;
    @Value("${novartc.social.interact:true}") private boolean interact;

    static String related(String a, String b) {
        return "(" + a + "=" + b + " OR EXISTS (SELECT 1 FROM im_social_friend sf WHERE sf.user_id=" + a + " AND sf.friend_id=" + b + "))";
    }

    static final String READ = "(p.status='PUBLISHED' AND (p.author_id=:v OR (p.visibility='FRIENDS' AND "
            + related(":v", "p.author_id") + ")))";
    static final String FEED = READ + " AND p.visibility='FRIENDS' AND NOT EXISTS (SELECT 1 FROM im_social_preference m "
            + "WHERE m.owner_id=:v AND m.target_id=p.author_id AND m.muted=1)";

    // 互动者要仍能读取原帖，同时也必须是查看者本人或其有效好友。
    static String actor(String who) {
        return "(p.visibility='FRIENDS' AND " + related("p.author_id", who) + " AND " + related(":v", who) + ")";
    }

    static final String COMMENT = "(c.status='PUBLISHED' AND " + actor("c.author_id")
            + " AND (c.root_id IS NULL OR (r.id=c.root_id AND r.post_id=p.id AND r.root_id IS NULL AND r.status='PUBLISHED' AND "
            + actor("r.author_id") + ")))";
    static final String COMMENT_FROM = " FROM im_post_comment c JOIN im_post p ON p.id=c.post_id LEFT JOIN im_post_comment r ON r.id=c.root_id ";

    public static ApplicationException unavailable() {
        return new ApplicationException(404, "内容不可用");
    }

    boolean enabledFor(String userId) {
        return enabled && userId != null && !userId.isBlank() && (allowUsers.isBlank()
                || Arrays.stream(allowUsers.split(",")).map(String::trim).anyMatch(userId::equals));
    }

    public void requireAccess(String userId) {
        if (!enabledFor(userId)) throw new ApplicationException(403, "朋友圈尚未向当前账号开放");
    }

    public void requireWriter(String userId) {
        requireAccess(userId);
        if (!publish) throw new ApplicationException("动态发布暂时关闭");
        moderation.requireAllowed(userId);
    }

    void requireInteraction(String userId) {
        requireAccess(userId);
        if (!interact) throw new ApplicationException("动态互动暂时关闭");
        moderation.requireAllowed(userId);
    }

    public boolean canSeeProfile(String viewer, String owner) {
        return enabledFor(viewer) && owner != null && Boolean.TRUE.equals(db.queryForObject(
                "SELECT " + related(":v", ":owner"), Map.of("v", viewer, "owner", owner), Boolean.class));
    }

    public boolean canRead(String viewer, long postId) {
        return enabledFor(viewer) && Boolean.TRUE.equals(db.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM im_post p WHERE p.id=:id AND " + READ + ")",
                Map.of("v", viewer, "id", postId), Boolean.class));
    }

    public boolean canReceiveFeed(String viewer, long postId) {
        return enabledFor(viewer) && Boolean.TRUE.equals(db.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM im_post p WHERE p.id=:id AND " + FEED + ")",
                Map.of("v", viewer, "id", postId), Boolean.class));
    }

    public void requireReadable(String viewer, long postId) {
        if (!canRead(viewer, postId)) throw unavailable();
    }

    public void requireComment(String viewer, long commentId) {
        requireAccess(viewer);
        if (!Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1" + COMMENT_FROM
                + "WHERE c.id=:id AND " + READ + " AND " + COMMENT + ")", Map.of("id", commentId, "v", viewer), Boolean.class))) {
            throw unavailable();
        }
    }
}
