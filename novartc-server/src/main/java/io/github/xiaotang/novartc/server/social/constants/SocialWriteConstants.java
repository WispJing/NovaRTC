package io.github.xiaotang.novartc.server.social.constants;

import java.util.regex.Pattern;

/**
 * 朋友圈写入使用的幂等约定及提示。
 */
public final class SocialWriteConstants {
    private SocialWriteConstants() {
    }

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

}
