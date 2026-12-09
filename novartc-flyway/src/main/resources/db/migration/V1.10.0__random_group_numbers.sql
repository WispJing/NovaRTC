-- 群号对外展示；保留群 ID 和会话 ID，仅替换所有现有群的群号（含已删除记录）。
-- 执行迁移时应停止建群写入；MySQL DDL 会隐式提交，执行前请备份。
DROP PROCEDURE IF EXISTS migrate_random_group_numbers;
DELIMITER $$
CREATE PROCEDURE migrate_random_group_numbers()
BEGIN
    DECLARE done INT DEFAULT 0;
    DECLARE group_id CHAR(32);
    DECLARE candidate VARCHAR(10);
    DECLARE duplicate_count INT DEFAULT 0;
    DECLARE attempts INT DEFAULT 0;
    DECLARE group_cursor CURSOR FOR SELECT id FROM im_group_chat ORDER BY id;
    DECLARE CONTINUE HANDLER FOR NOT FOUND SET done = 1;

    OPEN group_cursor;
    group_loop: LOOP
        FETCH group_cursor INTO group_id;
        IF done = 1 THEN
            LEAVE group_loop;
        END IF;
        SET attempts = 0;
        number_loop: LOOP
            SET attempts = attempts + 1;
            IF attempts > 1000 THEN
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = '无法分配唯一群号';
            END IF;
            SET candidate = CONCAT(
                FLOOR(1 + RAND() * 9), FLOOR(1 + RAND() * 9),
                FLOOR(1 + RAND() * 9), FLOOR(1 + RAND() * 9),
                FLOOR(1 + RAND() * 9), FLOOR(1 + RAND() * 9),
                FLOOR(1 + RAND() * 9), FLOOR(1 + RAND() * 9),
                FLOOR(1 + RAND() * 9), FLOOR(1 + RAND() * 9)
            );
            SELECT COUNT(*) INTO duplicate_count FROM im_group_chat WHERE group_num = candidate;
            IF duplicate_count = 0 THEN
                UPDATE im_group_chat SET group_num = candidate WHERE id = group_id;
                LEAVE number_loop;
            END IF;
        END LOOP;
    END LOOP;
    CLOSE group_cursor;
END$$
DELIMITER ;
CALL migrate_random_group_numbers();
DROP PROCEDURE migrate_random_group_numbers;
