package io.github.xiaotang.novartc.server.social.constants;

import java.util.Set;
import java.util.regex.Pattern;

import static io.github.xiaotang.novartc.server.social.constants.SocialValues.*;

/** 朋友圈发件箱的协议约定、状态与诊断信息。 */
public final class SocialEventConstants {
    private SocialEventConstants() {}

    public static final Set<String> EVENT_KINDS = Set.of(FEED, NOTICE, REFRESH, INVALIDATE, READ);
    public static final String EVENT_ID_PREFIX = "social:";
    public static final String EVENT_SENDER = "system";
    public static final String POST_SUBSCRIPTIONS = "socialPosts";
    public static final Pattern POST_ID_PATTERN = SOCIAL_ID_PATTERN;
    public static final int SUBSCRIPTION_LIMIT = 64;
    public static final String EVENT_SERVER_ONLY = "不支持客户端发送朋友圈事件";
    public static final String INVALID_EVENT = "无效的朋友圈提示";
    public static final String READ_ONLY_EVENT = "只读事务不能写入朋友圈提示";

    public static final String WORKER_PREFIX = "social-delivery-";
    public static final String POLL_INTERVAL = "${novartc.social.outbox-poll-interval-seconds:60}";
    public static final String CURSOR_STATE = "HEAD";
    public static final String SENT_STATE = "SENT";
    public static final String DEAD_STATE = "DEAD";
    public static final String RECOVERY_LOG = "朋友圈事件处理暂停，等待租约恢复: {}";
    public static final String DEAD_LOG = "朋友圈事件重试耗尽: eventId={}, error={}";
    public static final String RETRY_LOG = "朋友圈事件交接失败: eventId={}, attempt={}";
    public static final String ARCHIVE_LOG = "朋友圈已发事件清理失败: {}";

}
