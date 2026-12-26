package io.github.xiaotang.novartc.server.social;

import io.github.xiaotang.novartc.common.exception.ApplicationException;
import lombok.RequiredArgsConstructor;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.Map;

import static io.github.xiaotang.novartc.server.social.constants.SocialTimelineConstants.*;
import static io.github.xiaotang.novartc.server.social.constants.SocialValues.*;

/** 入口灰度和写入开关；单条鉴权与时间线共用 MyBatis 可见性条件。 */
@Service
@RequiredArgsConstructor
public class SocialPolicy {
    private final SqlSessionTemplate db;
    private final SocialModeration moderation;
    @Value(ENABLED_PROPERTY) private boolean enabled;
    @Value(ALLOW_USERS) private String allowUsers;
    @Value(PUBLISH_SWITCH) private boolean publish;
    @Value(INTERACT_SWITCH) private boolean interact;

    public static ApplicationException unavailable() {
        return new ApplicationException(404, UNAVAILABLE);
    }

    boolean enabledFor(String userId) {
        return enabled && userId != null && !userId.isBlank() && (allowUsers.isBlank()
                || Arrays.stream(allowUsers.split(USER_SEPARATOR)).map(String::trim).anyMatch(userId::equals));
    }

    public void requireAccess(String userId) {
        if (!enabledFor(userId)) throw new ApplicationException(403, ACCESS_DENIED);
    }

    public void requireWriter(String userId) {
        requireAccess(userId);
        if (!publish) throw new ApplicationException(PUBLISH_DISABLED);
        moderation.requireAllowed(userId);
    }

    void requireInteraction(String userId) {
        requireAccess(userId);
        if (!interact) throw new ApplicationException(INTERACTION_DISABLED);
        moderation.requireAllowed(userId);
    }

    public boolean canSeeProfile(String viewer, String owner) {
        return enabledFor(viewer) && owner != null && Boolean.TRUE.equals(
                db.selectOne(CAN_SEE_PROFILE, Map.of(VIEWER, viewer, OWNER, owner)));
    }

    public boolean canRead(String viewer, long postId) {
        return enabledFor(viewer) && allowed(CAN_READ, viewer, postId);
    }

    public boolean canReceiveFeed(String viewer, long postId) {
        return enabledFor(viewer) && allowed(CAN_RECEIVE_FEED, viewer, postId);
    }

    private boolean allowed(String query, String viewer, long id) {
        return Boolean.TRUE.equals(db.selectOne(query, Map.of(VIEWER, viewer, ID, id)));
    }

    public void requireReadable(String viewer, long postId) {
        if (!canRead(viewer, postId)) throw unavailable();
    }

    public void requireComment(String viewer, long commentId) {
        requireAccess(viewer);
        if (!allowed(CAN_READ_COMMENT, viewer, commentId)) throw unavailable();
    }
}
