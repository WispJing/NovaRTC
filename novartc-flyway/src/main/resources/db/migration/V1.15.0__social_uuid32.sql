-- 停止动态写入、投递和媒体回收后执行，完成后再启动新版服务。
-- 历史数字 ID 原值转为十进制字符串，保持引用、幂等键、通知和审计记录有效。
-- 新 ID 由应用 StringUtil.uuid32() 提供。UUID 不表示时间，翻页以时间为主、ID 为次。
ALTER TABLE im_post
    MODIFY id CHAR(32) NOT NULL;

ALTER TABLE im_post_media
    MODIFY id CHAR(32) NOT NULL,
    MODIFY post_id CHAR(32) NULL;

ALTER TABLE im_social_cover
    MODIFY media_id CHAR(32) NOT NULL;

ALTER TABLE im_post_like
    MODIFY id CHAR(32) NOT NULL,
    MODIFY post_id CHAR(32) NOT NULL,
    DROP INDEX ix_like_active,
    ADD KEY ix_like_active (post_id, active, created_at, id);

ALTER TABLE im_post_comment
    MODIFY id CHAR(32) NOT NULL,
    MODIFY post_id CHAR(32) NOT NULL,
    MODIFY root_id CHAR(32) NULL,
    DROP INDEX ix_comment_thread,
    DROP INDEX ix_comment_page,
    ADD KEY ix_comment_thread (post_id, root_id, status, created_at, id),
    ADD KEY ix_comment_page (post_id, status, created_at, id);

ALTER TABLE im_social_preference
    MODIFY id CHAR(32) NOT NULL,
    ADD KEY ix_preference_page (owner_id, updated_at, id);

ALTER TABLE im_social_notice
    MODIFY id CHAR(32) NOT NULL,
    MODIFY post_id CHAR(32) NULL,
    MODIFY comment_id CHAR(32) NULL,
    DROP INDEX ix_notifications,
    ADD KEY ix_notifications (recipient_id, invalid_at, created_at, id);

-- event_id 保持原长度以兼容已投递的带横线 UUID 及历史 v: 水位键。
-- 水位行不再依赖拼接的主键；每位接收人和栏目仅允许一条 HEAD，普通事件不受限。
ALTER TABLE im_social_outbox
    MODIFY event_id VARCHAR(64) NOT NULL COMMENT '新事件及水位使用 uuid32，兼容历史事件标识',
    MODIFY post_id CHAR(32) NULL COMMENT '可见性复核目标，失效类事件始终为空',
    ADD COLUMN head_key TINYINT GENERATED ALWAYS AS (IF(state='HEAD', 1, NULL)) STORED,
    ADD UNIQUE KEY uk_social_head (recipient_id, kind, head_key);

ALTER TABLE im_social_report
    MODIFY id CHAR(32) NOT NULL,
    MODIFY target_id CHAR(32) NOT NULL,
    MODIFY post_id CHAR(32) NOT NULL COMMENT '用于原帖加锁及未结案资源保全',
    MODIFY appeal_of CHAR(32) NULL COMMENT '每次下架决定只允许一次复核',
    DROP INDEX idx_social_report_work,
    DROP INDEX idx_social_report_mine,
    DROP INDEX idx_social_report_author,
    ADD KEY idx_social_report_work (status, created_at, id),
    ADD KEY idx_social_report_mine (reporter_id, created_at, id),
    ADD KEY idx_social_report_author (author_id, created_at, id);

ALTER TABLE im_social_restriction
    MODIFY report_id CHAR(32) NOT NULL;
