package io.github.xiaotang.novartc.server.social.constants;

/** 动态时间线接口、可见性查询、分页与访问控制。 */
public final class SocialTimelineConstants {
    private SocialTimelineConstants() {}

    public static final String ROOT_PATTERN = SocialValues.API_ROOT + "/**";
    public static final String COUNT = "count";
    public static final String UNREAD = "unread";
    public static final String LATEST_POST_ID = "latestPostId";

    private static final String NS = "social.timeline.";
    public static final String CAN_SEE_PROFILE = NS + "canSeeProfile";
    public static final String CAN_READ = NS + "canRead";
    public static final String CAN_RECEIVE_FEED = NS + "canReceiveFeed";
    public static final String CAN_READ_COMMENT = NS + "canReadComment";
    public static final String QUERY_FEED = NS + "feed";
    public static final String QUERY_DETAIL = NS + "detail";
    public static final String QUERY_LATEST = NS + "latest";
    public static final String QUERY_MEDIA = NS + "media";
    public static final String LIKE_PREVIEW = NS + "likePreview";
    public static final String COMMENT_PREVIEW = NS + "commentPreview";
    public static final String QUERY_COMMENTS = NS + "comments";
    public static final String QUERY_LIKES = NS + "likes";
    public static final String QUERY_PREFERENCES = NS + "preferences";
    public static final String VIEWER = "viewer";
    public static final String OWNER = "owner";
    public static final String ID = "id";
    public static final String IDS = "ids";
    public static final String POST_ID = "postId";
    public static final String PARENT = "parent";
    public static final String EDGE = "edge";
    public static final String TAKE = "take";

    public static final String FEED_SCOPE = ":feed:";
    public static final String COMMENTS_SCOPE = ":comments:";
    public static final String LIKES_SCOPE = ":likes:";
    public static final String PREFERENCES_SCOPE = ":preferences";
    public static final String KEY_SEPARATOR = ":";
    public static final String USER_SEPARATOR = ",";
    public static final String EMPTY = "";
    public static final String MAC_ALGORITHM = "HmacSHA256";
    public static final String SIGN_SEPARATOR = "\n";
    public static final String CURSOR_SEPARATOR = ".";
    public static final String CURSOR_SPLIT = "\\.";

    public static final String WRITE_LIMIT = "${novartc.social.writes-per-minute:60}";
    public static final String UPLOAD_LIMIT = "${novartc.social.uploads-per-minute:30}";
    public static final String REPORT_LIMIT = "${novartc.social.reports-per-minute:5}";
    public static final String NO_STORE = "private, no-store";
    public static final String CREATE_SUFFIX = "/create";
    public static final String UPLOAD_SUFFIX = "/upload";
    public static final String SET_SUFFIX = "/set";
    public static final String APPEAL_SUFFIX = "/appeal";
    public static final String REPORT_PATH = "/report/";
    public static final String LIMIT_PREFIX = "social:limit:";
    public static final String USER_KEY = ":user:";
    public static final String IP_KEY = ":ip:";
    public static final String INTERACTION_KEY = "interaction:";
    public static final String RETRY_AFTER = "retryAfter";

    public static final String UNAVAILABLE = "内容不可用";
    public static final String ACCESS_DENIED = "动态尚未向当前账号开放";
    public static final String PUBLISH_DISABLED = "动态发布暂时关闭";
    public static final String INTERACTION_DISABLED = "动态互动暂时关闭";
    public static final String SCENE_DISABLED = "该栏目尚未开放";
    public static final String SECRET_TOO_SHORT = "动态游标密钥至少 32 字节";
    public static final String INVALID_CURSOR = "分页已失效，请刷新";
    public static final String RATE_LIMITED = "操作过于频繁，请稍后再试";
    public static final String REQUEST_LOG = "动态请求: {} {} 状态={} 耗时={}ms";
    public static final String ERROR_LOG = "动态服务异常: method={}, path={}, type={}";
    public static final String SERVICE_ERROR = "动态服务暂不可用，请稍后重试";

    public static boolean isSocialPath(String path) {
        return path.startsWith(SocialValues.API_ROOT + "/") || path.startsWith(SocialValues.ADMIN_ROOT + "/");
    }
}
