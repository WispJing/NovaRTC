package io.github.xiaotang.novartc.server.entity.mongodb;

/**
 * 消息分发任务的生命周期状态，不表示接收设备的送达或已读状态。
 * MongoDB 直接存储枚举名，重命名时需兼容已有任务。
 */
public enum DispatchStatus {
    /**
     * 待分发：消息已入库，等待即时分发器或后台扫描首次领取。
     */
    PENDING,

    /**
     * 分发中：实例已取得租约，若未及时回写结果，租约到期后可重新抢占。
     */
    PROCESSING,

    /**
     * 待重试：交接失败后等待退避期结束，或人工重放后等待重新领取。
     */
    RETRY,

    /**
     * 分发完成：已完成本地写入、交给消息队列，或当前无需实时投递。
     */
    DISPATCHED,

    /**
     * 死信：已耗尽自动重试预算，管理员可将未撤回的任务重新置为 {@link #RETRY}。
     */
    DEAD
}
