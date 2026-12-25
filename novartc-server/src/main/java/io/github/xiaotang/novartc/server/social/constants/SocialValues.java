package io.github.xiaotang.novartc.server.social.constants;

/** 朋友圈跨域业务字典。持久化值、消息协议和接口值保持一致。 */
public final class SocialValues {
    private SocialValues() {}

    public static final String API_ROOT = "/api/social";
    public static final String ADMIN_ROOT = "/admin/social";
    public static final String ENABLED_PROPERTY = "${novartc.social.enabled:false}";
    public static final String ALLOW_USERS = "${novartc.social.allow-users:}";
    public static final String PUBLISH_SWITCH = "${novartc.social.publish:true}";
    public static final String INTERACT_SWITCH = "${novartc.social.interact:true}";
    public static final String CURSOR_SECRET = "${novartc.social.cursor-secret:}";

    public static final String PUBLISHED = "PUBLISHED";
    public static final String PENDING = "PENDING";
    public static final String HIDDEN = "HIDDEN";
    public static final String DELETED = "DELETED";
    public static final String FRIENDS = "FRIENDS";
    public static final String SELF = "SELF";
    public static final String PROFILE = "PROFILE";
    public static final String MUTE = "MUTE";
    public static final String BLOCK = "BLOCK";

    public static final String FEED = "FEED";
    public static final String REFRESH = "REFRESH";
    public static final String INVALIDATE = "INVALIDATE";
    public static final String NOTICE = "NOTICE";
    public static final String READ = "READ";
    public static final String POST = "POST";
    public static final String COMMENT = "COMMENT";
    public static final String LIKE = "LIKE";
    public static final String REPLY = "REPLY";
    public static final String REPORT = "REPORT";
    public static final String MODERATION = "MODERATION";
    public static final String REVIEW = "REVIEW";
    public static final String APPEAL = "APPEAL";
    public static final String OPEN = "OPEN";
    public static final String PROCESSING = "PROCESSING";
    public static final String RESOLVED = "RESOLVED";
    public static final String REJECTED = "REJECTED";
}
