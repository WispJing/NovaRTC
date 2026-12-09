ALTER TABLE im_group_chat
    ADD COLUMN announcement TEXT NULL,
    ADD COLUMN mute_all TINYINT NOT NULL DEFAULT 0;

ALTER TABLE im_group_member
    ADD COLUMN member_role VARCHAR(16) NOT NULL DEFAULT 'MEMBER',
    ADD COLUMN mute_until DATETIME NULL;

-- Preserve existing groups by assigning their earliest active member as owner.
UPDATE im_group_member m
JOIN (SELECT group_id, SUBSTRING_INDEX(GROUP_CONCAT(id ORDER BY joined_at, id), ',', 1) AS owner_id
      FROM im_group_member WHERE is_deleted = 0 GROUP BY group_id) first_member
  ON first_member.owner_id = m.id
SET m.member_role = 'OWNER';
