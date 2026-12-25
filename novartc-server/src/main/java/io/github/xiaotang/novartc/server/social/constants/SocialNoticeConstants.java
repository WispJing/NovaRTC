package io.github.xiaotang.novartc.server.social.constants;

/** 个人通知和授权分发共用的查询及稳定协议值。 */
public final class SocialNoticeConstants {
    private SocialNoticeConstants() {}

    private static final String NS = "social.notice.";
    public static final String POST_AUDIENCE = NS + "postAudience";
    public static final String RECIPIENTS = NS + "recipients";
    public static final String INSERT_NOTICE = NS + "insertNotice";
    public static final String COMMENT_TARGETS = NS + "commentTargets";
    public static final String COUNT_UNREAD = NS + "countUnread";
    public static final String LIST_NOTICES = NS + "listNotices";
    public static final String MARK_READ = NS + "markRead";

    public static final String VIEWER = "viewer";
    public static final String POST_ID = "postId";
    public static final String COMMENT_ID = "commentId";
    public static final String STATUS = "status";
    public static final String EDGE = "edge";
    public static final String TAKE = "take";
    public static final String IDS = "ids";
    public static final String COMMENT_KEY = "comment:";
    public static final String CURSOR_SCOPE = ":notices";
    public static final String SELECT_NOTICES = "请选择要标记的通知";
}
