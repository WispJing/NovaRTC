-- 每个接收人和栏目保留一条 HEAD 水位；业务事件可独立归档，旧版本不会被复用。
CREATE TABLE im_social_outbox (
    event_id      VARCHAR(64) NOT NULL COMMENT '事件 UUID，HEAD 水位行以 v: 开头',
    recipient_id  CHAR(32) NOT NULL,
    kind          VARCHAR(16) NOT NULL COMMENT 'FEED/NOTICE/REFRESH/INVALIDATE/READ，同时作为版本范围',
    post_id       BIGINT NULL COMMENT '可见性复核目标，失效类事件始终为空',
    version       BIGINT NOT NULL DEFAULT 0,
    state         VARCHAR(12) NOT NULL COMMENT 'HEAD 水位/PENDING 待发或租约中/SENT 已交接/DEAD 待人工补发',
    attempts      INT NOT NULL DEFAULT 0 COMMENT '领取次数，也是租约写回凭据',
    next_retry_at DATETIME(3) NULL COMMENT 'UTC 待发时间或租约到期时间',
    created_at    DATETIME(3) NOT NULL COMMENT 'UTC',
    sent_at       DATETIME(3) NULL COMMENT 'UTC 交接完成时间，不代表客户端已读',
    PRIMARY KEY (event_id),
    KEY idx_social_due (state, next_retry_at, event_id),
    KEY idx_social_sent (state, sent_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='朋友圈提示发件箱';
