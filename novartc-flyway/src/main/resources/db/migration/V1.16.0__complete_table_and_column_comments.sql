ALTER TABLE im_group_chat
    MODIFY announcement TEXT NULL COMMENT '群公告内容',
    MODIFY mute_all TINYINT NOT NULL DEFAULT 0 COMMENT '全员禁言：0 关闭，1 开启（群主和管理员除外）';

ALTER TABLE im_group_member
    MODIFY member_role VARCHAR(16) NOT NULL DEFAULT 'MEMBER' COMMENT '群内角色：OWNER 群主，ADMIN 管理员，MEMBER 普通成员',
    MODIFY mute_until DATETIME NULL COMMENT '成员禁言截止时间（UTC）';

ALTER TABLE im_post
    COMMENT = '朋友圈动态表',
    MODIFY id CHAR(32) NOT NULL COMMENT '动态ID',
    MODIFY author_id CHAR(32) NOT NULL COMMENT '发布用户ID',
    MODIFY body TEXT NOT NULL COMMENT '动态正文',
    MODIFY visibility VARCHAR(16) NOT NULL COMMENT '可见范围：FRIENDS 好友可见，SELF 仅自己可见',
    MODIFY status VARCHAR(16) NOT NULL COMMENT '动态状态：PENDING 待审核，PUBLISHED 已发布，HIDDEN 已下架，DELETED 已删除',
    MODIFY version INT NOT NULL DEFAULT 1 COMMENT '动态版本号',
    MODIFY request_id VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '发布请求幂等标识，同一用户下唯一',
    MODIFY payload_hash CHAR(64) NOT NULL COMMENT '发布请求内容摘要，用于校验重试内容是否一致',
    MODIFY published_at DATETIME(3) NULL COMMENT '发布时间（UTC）',
    MODIFY deleted_at DATETIME(3) NULL COMMENT '删除时间（UTC）',
    MODIFY created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)) COMMENT '创建时间（UTC）',
    MODIFY updated_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）';

ALTER TABLE im_post_media
    COMMENT = '朋友圈动态及封面媒体表',
    MODIFY id CHAR(32) NOT NULL COMMENT '媒体ID',
    MODIFY owner_id CHAR(32) NOT NULL COMMENT '媒体所属用户ID',
    MODIFY post_id CHAR(32) NULL COMMENT '关联动态ID，未绑定动态时为空',
    MODIFY object_key VARCHAR(512) NULL COMMENT '原图对象存储键',
    MODIFY thumb_key VARCHAR(512) NULL COMMENT '缩略图对象存储键',
    MODIFY width INT NULL COMMENT '图片宽度（像素）',
    MODIFY height INT NULL COMMENT '图片高度（像素）',
    MODIFY bytes BIGINT NULL COMMENT '图片大小（字节）',
    MODIFY position INT NULL COMMENT '图片在动态中的展示顺序',
    MODIFY state VARCHAR(20) NOT NULL COMMENT '媒体状态：UPLOADING 上传中，READY 可用，BOUND 已绑定动态，COVER 封面，PURGING 回收中',
    MODIFY created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)) COMMENT '创建时间（UTC）';

ALTER TABLE im_social_cover
    COMMENT = '朋友圈个人主页封面表',
    MODIFY user_id CHAR(32) NOT NULL COMMENT '主页所属用户ID',
    MODIFY media_id CHAR(32) NOT NULL COMMENT '当前封面媒体ID';

ALTER TABLE im_post_like
    COMMENT = '朋友圈动态点赞表',
    MODIFY id CHAR(32) NOT NULL COMMENT '点赞记录ID',
    MODIFY post_id CHAR(32) NOT NULL COMMENT '动态ID',
    MODIFY user_id CHAR(32) NOT NULL COMMENT '点赞用户ID',
    MODIFY active TINYINT NOT NULL DEFAULT 1 COMMENT '点赞状态：0 已取消，1 已点赞',
    MODIFY created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)) COMMENT '创建时间（UTC）',
    MODIFY updated_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）';

ALTER TABLE im_post_comment
    COMMENT = '朋友圈动态评论及回复表',
    MODIFY id CHAR(32) NOT NULL COMMENT '评论ID',
    MODIFY post_id CHAR(32) NOT NULL COMMENT '动态ID',
    MODIFY author_id CHAR(32) NOT NULL COMMENT '评论用户ID',
    MODIFY root_id CHAR(32) NULL COMMENT '根评论ID，一级评论为空',
    MODIFY body TEXT NOT NULL COMMENT '评论正文',
    MODIFY status VARCHAR(16) NOT NULL COMMENT '评论状态：PENDING 待审核，PUBLISHED 已发布，HIDDEN 已下架，DELETED 已删除',
    MODIFY request_id VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '评论请求幂等标识，同一用户下唯一',
    MODIFY payload_hash CHAR(64) NOT NULL COMMENT '评论请求内容摘要，用于校验重试内容是否一致',
    MODIFY created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)) COMMENT '创建时间（UTC）';

ALTER TABLE im_social_preference
    COMMENT = '朋友圈用户屏蔽与拉黑设置表',
    MODIFY id CHAR(32) NOT NULL COMMENT '设置记录ID',
    MODIFY owner_id CHAR(32) NOT NULL COMMENT '发起设置的用户ID',
    MODIFY target_id CHAR(32) NOT NULL COMMENT '设置针对的用户ID',
    MODIFY muted TINYINT NOT NULL DEFAULT 0 COMMENT '是否在动态流中隐藏对方动态：0 否，1 是',
    MODIFY blocked TINYINT NOT NULL DEFAULT 0 COMMENT '是否在朋友圈拉黑对方：0 否，1 是',
    MODIFY updated_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）';

ALTER TABLE im_social_notice
    COMMENT = '朋友圈用户通知表',
    MODIFY id CHAR(32) NOT NULL COMMENT '通知ID',
    MODIFY recipient_id CHAR(32) NOT NULL COMMENT '接收用户ID',
    MODIFY actor_id CHAR(32) NULL COMMENT '触发通知的用户ID',
    MODIFY kind VARCHAR(32) NOT NULL COMMENT '通知类型，如点赞、评论、回复或审核通知',
    MODIFY post_id CHAR(32) NULL COMMENT '关联动态ID',
    MODIFY comment_id CHAR(32) NULL COMMENT '关联评论ID',
    MODIFY event_key VARCHAR(191) NOT NULL COMMENT '通知事件去重键，同一接收人下唯一',
    MODIFY reason TEXT NULL COMMENT '通知原因说明',
    MODIFY read_at DATETIME(3) NULL COMMENT '已读时间（UTC），为空表示未读',
    MODIFY invalid_at DATETIME(3) NULL COMMENT '失效时间（UTC），为空表示未失效',
    MODIFY created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)) COMMENT '创建时间（UTC）';

ALTER TABLE im_social_outbox
    MODIFY recipient_id CHAR(32) NOT NULL COMMENT '提示接收用户ID',
    MODIFY version BIGINT NOT NULL DEFAULT 0 COMMENT '按接收人与栏目递增的事件版本号',
    MODIFY head_key TINYINT GENERATED ALWAYS AS (IF(state='HEAD', 1, NULL)) STORED COMMENT '水位行唯一标记：HEAD 为1，普通事件为空';

ALTER TABLE im_social_report
    MODIFY id CHAR(32) NOT NULL COMMENT '审核工单ID',
    MODIFY target_id CHAR(32) NOT NULL COMMENT '审核目标ID，根据目标类型关联动态或评论',
    MODIFY author_id CHAR(32) NOT NULL COMMENT '被审核内容的作者ID',
    MODIFY reason VARCHAR(500) NOT NULL COMMENT '举报、送审或申诉原因',
    MODIFY handler_id CHAR(32) NULL COMMENT '处理工单的管理员ID',
    MODIFY decision_reason VARCHAR(160) NULL COMMENT '审核决定理由',
    MODIFY before_status VARCHAR(16) NULL COMMENT '处置前的内容状态',
    MODIFY after_status VARCHAR(16) NULL COMMENT '处置后的内容状态',
    MODIFY created_at DATETIME(3) NOT NULL COMMENT '工单创建时间（UTC）',
    MODIFY handled_at DATETIME(3) NULL COMMENT '工单处理时间（UTC）',
    MODIFY active_key TINYINT GENERATED ALWAYS AS (IF(status IN ('OPEN', 'PROCESSING'), 1, NULL)) STORED COMMENT '未结工单去重标记：待处理或处理中为1，已结案为空';

ALTER TABLE im_social_restriction
    MODIFY user_id CHAR(32) NOT NULL COMMENT '被限制发布的用户ID',
    MODIFY report_id CHAR(32) NOT NULL COMMENT '关联审核工单ID',
    MODIFY handler_id CHAR(32) NOT NULL COMMENT '操作管理员ID',
    MODIFY reason VARCHAR(160) NOT NULL COMMENT '禁发策略操作原因',
    MODIFY active TINYINT NOT NULL COMMENT '禁发策略开关：0 关闭，1 开启',
    MODIFY expires_at DATETIME(3) NULL COMMENT '禁发截止时间（UTC）',
    MODIFY updated_at DATETIME(3) NOT NULL COMMENT '策略更新时间（UTC）';
