package io.github.xiaotang.novartc.server.entity.mongodb;

/** 消息分发任务使用的 MongoDB 字段路径，供索引、查询及原子更新共用。 */
public final class DispatchFields {
    private DispatchFields() {}

    /** 服务端消息编号，用于定位分发任务，区别于 MongoDB 文档主键。 */
    public static final String MESSAGE_ID = "message_id";
    /** 消息撤回标记；已撤回的消息禁止抢占和重放。 */
    public static final String RECALLED = "recalled";
    /** 消息文档内嵌的分发任务，撤回时整体移除。 */
    public static final String DISPATCH = "dispatch";

    /** 当前分发状态，取值见 {@link DispatchStatus}。 */
    public static final String STATUS = DISPATCH + ".status";
    /** 本轮领取次数，包含首次抢占和过期接管，人工重放时清零。 */
    public static final String ATTEMPTS = DISPATCH + ".attempts";
    /** 后台扫描可再次领取任务的 UTC 时间；处理中等于租约到期时间，终态移除。 */
    public static final String NEXT_RETRY_AT = DISPATCH + ".nextRetryAt";

    /** 当前租约的 UTC 到期时间，到期后其他实例可接管。 */
    public static final String LEASE_UNTIL = DISPATCH + ".leaseUntil";
    /** 当前持有租约的分发器实例标识。 */
    public static final String LEASE_OWNER = DISPATCH + ".leaseOwner";
    /** 每次抢占递增的版本号，防止旧任务回写时覆盖新租约的结果。 */
    public static final String LEASE_VERSION = DISPATCH + ".leaseVersion";

    /** 最近一次失败的异常类型或原因标识，不存储消息正文。 */
    public static final String LAST_ERROR = DISPATCH + ".lastError";
    /** 最近一次将死信重新入队的管理员 ID。 */
    public static final String LAST_REPLAY_BY = DISPATCH + ".lastReplayBy";
    /** 最近一次人工重放的 UTC 时间。 */
    public static final String LAST_REPLAY_AT = DISPATCH + ".lastReplayAt";
    /** 人工重放累计次数，不包含自动重试。 */
    public static final String REPLAYS = DISPATCH + ".replays";
}
