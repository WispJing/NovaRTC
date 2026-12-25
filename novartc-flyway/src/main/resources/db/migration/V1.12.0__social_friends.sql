-- 朋友圈 P0/P1。用户标识与 im_user 对齐；媒体、正文和事件以独立生命周期管理。
CREATE TABLE im_post (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    author_id CHAR(32) NOT NULL,
    body TEXT NOT NULL,
    visibility VARCHAR(16) NOT NULL,
    status VARCHAR(16) NOT NULL,
    version INT NOT NULL DEFAULT 1,
    request_id VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    payload_hash CHAR(64) NOT NULL,
    published_at DATETIME(3),
    deleted_at DATETIME(3),
    created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
    updated_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)) ON UPDATE CURRENT_TIMESTAMP(3),
    UNIQUE KEY uk_post_request(author_id,request_id),
    KEY ix_post_author(author_id,status,published_at,id),
    KEY ix_post_feed(status,published_at,id),
    KEY ix_post_profile(author_id,created_at,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE im_post_media (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    owner_id CHAR(32) NOT NULL,
    post_id BIGINT,
    object_key VARCHAR(512), thumb_key VARCHAR(512),
    width INT, height INT, bytes BIGINT, position INT,
    state VARCHAR(20) NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
    UNIQUE KEY uk_media_order(post_id,position),
    KEY ix_media_owner(owner_id,state,created_at), KEY ix_media_cleanup(state,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE im_social_cover (
    user_id CHAR(32) NOT NULL PRIMARY KEY,
    media_id BIGINT NOT NULL UNIQUE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE im_post_like (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    post_id BIGINT NOT NULL, user_id CHAR(32) NOT NULL,
    active TINYINT NOT NULL DEFAULT 1,
    created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
    updated_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)) ON UPDATE CURRENT_TIMESTAMP(3),
    UNIQUE KEY uk_like(post_id,user_id), KEY ix_like_active(post_id,active,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE im_post_comment (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    post_id BIGINT NOT NULL, author_id CHAR(32) NOT NULL,
    root_id BIGINT, body TEXT NOT NULL, status VARCHAR(16) NOT NULL,
    request_id VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    payload_hash CHAR(64) NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
    UNIQUE KEY uk_comment_request(author_id,request_id),
    KEY ix_comment_thread(post_id,root_id,status,id), KEY ix_comment_page(post_id,status,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE im_social_preference (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    owner_id CHAR(32) NOT NULL, target_id CHAR(32) NOT NULL,
    muted TINYINT NOT NULL DEFAULT 0, blocked TINYINT NOT NULL DEFAULT 0,
    updated_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)) ON UPDATE CURRENT_TIMESTAMP(3),
    UNIQUE KEY uk_preference(owner_id,target_id), KEY ix_preference_target(target_id,owner_id),
    CHECK(owner_id<>target_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE im_social_notice (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    recipient_id CHAR(32) NOT NULL, actor_id CHAR(32), kind VARCHAR(32) NOT NULL,
    post_id BIGINT, comment_id BIGINT, event_key VARCHAR(191) NOT NULL, reason TEXT,
    read_at DATETIME(3), invalid_at DATETIME(3),
    created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
    UNIQUE KEY uk_notification(recipient_id,event_key), KEY ix_notifications(recipient_id,invalid_at,id),
    KEY ix_unread(recipient_id,read_at,invalid_at,id), KEY ix_notice_post(post_id,comment_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 读时校验；不生成好友快照，不将单向残留或已拉黑的关系解释为好友。
CREATE VIEW im_social_friend AS
SELECT f.user_id, f.friend_id FROM im_friend f
JOIN im_friend r ON r.user_id=f.friend_id AND r.friend_id=f.user_id AND r.is_deleted=0
JOIN im_user u ON u.id=f.friend_id AND u.is_deleted=0
WHERE f.is_deleted=0 AND f.user_id<>f.friend_id
AND NOT EXISTS (SELECT 1 FROM im_social_preference b WHERE b.blocked=1 AND
    ((b.owner_id=f.user_id AND b.target_id=f.friend_id) OR (b.target_id=f.user_id AND b.owner_id=f.friend_id)))
AND NOT EXISTS (SELECT 1 FROM risk_blacklist b WHERE b.status=1 AND b.is_deleted=0 AND
    ((b.owner_user_id=f.user_id AND b.blocked_user_id=f.friend_id) OR (b.blocked_user_id=f.user_id AND b.owner_user_id=f.friend_id)));
