-- 工单只存目标引用；正文保留在原表，禁止把私密内容复制到通知或审计日志。
CREATE TABLE im_social_report (
    id BIGINT NOT NULL AUTO_INCREMENT,
    kind VARCHAR(12) NOT NULL COMMENT 'REPORT 用户举报、REVIEW 风险送审、APPEAL 作者复核',
    reporter_id CHAR(32) NOT NULL COMMENT '提交人；风险送审填写作者',
    target_type VARCHAR(12) NOT NULL COMMENT 'POST / COMMENT',
    target_id BIGINT NOT NULL,
    post_id BIGINT NOT NULL COMMENT '用于原帖加锁及未结案资源保全',
    author_id CHAR(32) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN / PROCESSING / RESOLVED / REJECTED',
    handler_id CHAR(32) NULL,
    decision VARCHAR(16) NULL COMMENT 'APPROVE / HIDE / RESTORE / REJECT',
    decision_reason VARCHAR(160) NULL,
    before_status VARCHAR(16) NULL,
    after_status VARCHAR(16) NULL,
    appeal_of BIGINT NULL COMMENT '每次下架决定只允许一次复核',
    created_at DATETIME(3) NOT NULL,
    handled_at DATETIME(3) NULL,
    active_key TINYINT GENERATED ALWAYS AS (IF(status IN ('OPEN', 'PROCESSING'), 1, NULL)) STORED,
    PRIMARY KEY (id),
    UNIQUE KEY uk_social_report_active (reporter_id, kind, target_type, target_id, active_key),
    UNIQUE KEY uk_social_report_appeal (appeal_of),
    KEY idx_social_report_work (status, id),
    KEY idx_social_report_mine (reporter_id, id),
    KEY idx_social_report_author (author_id, id),
    KEY idx_social_report_evidence (post_id, status),
    KEY idx_social_report_target (target_type, target_id, handled_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='动态内容审核工单';

-- 独立于 IM 禁言：仅影响动态域写入，不改变聊天、申诉及删除能力。
CREATE TABLE im_social_restriction (
    user_id CHAR(32) NOT NULL,
    report_id BIGINT NOT NULL,
    handler_id CHAR(32) NOT NULL,
    reason VARCHAR(160) NOT NULL,
    active TINYINT NOT NULL,
    expires_at DATETIME(3) NULL,
    updated_at DATETIME(3) NOT NULL,
    PRIMARY KEY (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='动态禁发策略';

-- 独立权限点，迁移不向普通管理员自动授予私密证据访问权。
INSERT INTO admin_menu (id, menu_code, menu_name, menu_type, sort_no, visible) VALUES
    ('a1000000000000000000000000000081', 'social:case:view', '动态工单列表', 'BUTTON', 81, 0),
    ('a1000000000000000000000000000082', 'social:case:evidence', '动态工单查证', 'BUTTON', 82, 0),
    ('a1000000000000000000000000000083', 'social:case:handle', '动态工单处置', 'BUTTON', 83, 0),
    ('a1000000000000000000000000000084', 'social:case:restrict', '动态禁发管理', 'BUTTON', 84, 0);
