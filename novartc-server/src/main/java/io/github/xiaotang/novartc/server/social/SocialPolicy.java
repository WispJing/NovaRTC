package io.github.xiaotang.novartc.server.social;

import io.github.xiaotang.novartc.common.exception.ApplicationException;
import io.github.xiaotang.novartc.server.mapper.SocialTimelineMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Arrays;

import static io.github.xiaotang.novartc.server.social.constants.SocialTimelineConstants.*;
import static io.github.xiaotang.novartc.server.social.constants.SocialValues.*;

/** 入口灰度和写入开关；单条鉴权与时间线共用 MyBatis 可见性条件。 */
@Service
@RequiredArgsConstructor
public class SocialPolicy {
    private final SocialTimelineMapper timeline;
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
        return enabledFor(viewer) && owner != null && timeline.canSeeProfile(viewer, owner);
    }

    public boolean canRead(String viewer, String postId) {
        return enabledFor(viewer) && timeline.canRead(viewer, postId);
    }

    public boolean canReceiveFeed(String viewer, String postId) {
        return enabledFor(viewer) && timeline.canReceiveFeed(viewer, postId);
    }

    public void requireReadable(String viewer, String postId) {
        if (!canRead(viewer, postId)) throw unavailable();
    }

    public void requireComment(String viewer, String commentId) {
        requireAccess(viewer);
        if (!timeline.canReadComment(viewer, commentId)) throw unavailable();
    }
}
