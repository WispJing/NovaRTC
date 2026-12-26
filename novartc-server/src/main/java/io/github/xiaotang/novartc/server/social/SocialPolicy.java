package io.github.xiaotang.novartc.server.social;

import io.github.xiaotang.novartc.common.exception.ApplicationException;
import io.github.xiaotang.novartc.server.mapper.SocialTimelineMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import static io.github.xiaotang.novartc.server.social.constants.SocialTimelineConstants.ACCESS_DENIED;
import static io.github.xiaotang.novartc.server.social.constants.SocialTimelineConstants.UNAVAILABLE;

/**
 * 登录与写入校验；单条鉴权与时间线共用 MyBatis 可见性条件。
 */
@Service
@RequiredArgsConstructor
public class SocialPolicy {
    private final SocialTimelineMapper timeline;
    private final SocialModeration moderation;

    public static ApplicationException unavailable() {
        return new ApplicationException(404, UNAVAILABLE);
    }

    private boolean authenticated(String userId) {
        return userId != null && !userId.isBlank();
    }

    public void requireAccess(String userId) {
        if (!authenticated(userId)) throw new ApplicationException(403, ACCESS_DENIED);
    }

    public void requireWriter(String userId) {
        requireAccess(userId);
        moderation.requireAllowed(userId);
    }

    void requireInteraction(String userId) {
        requireAccess(userId);
        moderation.requireAllowed(userId);
    }

    public boolean canSeeProfile(String viewer, String owner) {
        return authenticated(viewer) && owner != null && timeline.canSeeProfile(viewer, owner);
    }

    public boolean canRead(String viewer, String postId) {
        return authenticated(viewer) && timeline.canRead(viewer, postId);
    }

    public boolean canReceiveFeed(String viewer, String postId) {
        return authenticated(viewer) && timeline.canReceiveFeed(viewer, postId);
    }

    public void requireReadable(String viewer, String postId) {
        if (!canRead(viewer, postId)) throw unavailable();
    }

    public void requireComment(String viewer, String commentId) {
        requireAccess(viewer);
        if (!timeline.canReadComment(viewer, commentId)) throw unavailable();
    }
}
