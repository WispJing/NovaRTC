package io.github.xiaotang.novartc.server.social.constants;

/**
 * 个人通知和授权分发共用的查询及稳定协议值。
 */
public final class SocialNoticeConstants {
    private SocialNoticeConstants() {
    }

    public static final String VIEWER = "viewer";
    public static final String POST_ID = "postId";
    public static final String COMMENT_ID = "commentId";
    public static final String STATUS = "status";
    public static final String TS = SocialTimelineConstants.TS;
    public static final String EDGE = SocialTimelineConstants.EDGE;
    public static final String TAKE = SocialTimelineConstants.TAKE;
    public static final String IDS = "ids";
    public static final String COMMENT_KEY = "comment:";
    public static final String CURSOR_SCOPE = ":notices";
    public static final String SELECT_NOTICES = "请选择要标记的通知";
}
