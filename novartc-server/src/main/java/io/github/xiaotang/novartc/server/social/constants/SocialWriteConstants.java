package io.github.xiaotang.novartc.server.social.constants;

import java.util.regex.Pattern;

/** 朋友圈写入使用的幂等约定、提示及 MyBatis 语句标识。 */
public final class SocialWriteConstants {
    private SocialWriteConstants() {}

    public static final int MAX_POST_LENGTH = 1000;
    public static final int MAX_COMMENT_LENGTH = 300;

    public static final String EMPTY = "";
    public static final Pattern REQUEST_PATTERN = Pattern.compile("[a-zA-Z0-9_:-]{1,80}");
    public static final String DIGEST_ALGORITHM = "SHA-256";
    public static final String DIGEST_FORMAT = "%s:%s:%s";
    public static final String LIKE_KEY_FORMAT = "like:%s:%s";
    public static final String TOO_LONG = "正文超出字数限制";
    public static final String BAD_REQUEST_ID = "无效请求编号";
    public static final String REQUEST_CONFLICT = "请求编号已用于不同内容";
    public static final String BAD_VISIBILITY = "暂不支持该可见范围";
    public static final String BAD_CONTENT = "请输入正文或选择至多 " + SocialMediaConstants.MAX_POST_IMAGES + " 张图片";
    public static final String VERSION_CONFLICT = "动态已更新，请刷新";
    public static final String NARROW_ONLY = "只能收窄为仅自己可见";
    public static final String LIKE_REQUIRED = "请选择点赞状态";
    public static final String COMMENT_REQUIRED = "评论不能为空";
    public static final String BAD_PREFERENCE = "无效的隐私设置";

    public static final String ID = "id";
    public static final String AUTHOR = "author";
    public static final String BODY = "body";
    public static final String VISIBILITY = "visibility";
    public static final String STATUS = "status";
    public static final String REQUEST_ID = "requestId";
    public static final String HASH = "hash";
    public static final String POST_ID = "postId";
    public static final String ROOT_ID = "rootId";

    private static final String NS = "io.github.xiaotang.novartc.server.social.SocialWriteQueries.";
    public static final String LOCK_AUTHOR = NS + "lockAuthor";
    public static final String PRIOR_POST = NS + "priorPost";
    public static final String PRIOR_COMMENT = NS + "priorComment";
    public static final String CREATE_POST = NS + "createPost";
    public static final String PUBLISHED_TIME = NS + "publishedTime";
    public static final String LOCK_POST = NS + "lockPost";
    public static final String DELETE_POST = NS + "deletePost";
    public static final String INVALIDATE_NOTICES = NS + "invalidateNotices";
    public static final String NARROW = NS + "narrow";
    public static final String LIKED = NS + "liked";
    public static final String SET_LIKE = NS + "setLike";
    public static final String CANCEL_LIKE = NS + "cancelLike";
    public static final String INVALIDATE_LIKE = NS + "invalidateLike";
    public static final String LOCK_ROOT = NS + "lockRoot";
    public static final String CREATE_COMMENT = NS + "createComment";
    public static final String COMMENT_POST = NS + "commentPost";
    public static final String COMMENT_AUTHORS = NS + "commentAuthors";
    public static final String DELETE_COMMENTS = NS + "deleteComments";
    public static final String INVALIDATE_COMMENTS = NS + "invalidateComments";
    public static final String TARGET_USER = NS + "targetUser";
    public static final String ENABLE_PREFERENCE = NS + "enablePreference";
    public static final String DISABLE_PREFERENCE = NS + "disablePreference";
}
