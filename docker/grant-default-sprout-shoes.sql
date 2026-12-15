-- Local MariaDB CLI, before enabling shoe selection. Retain the result with the pre-grant backup.
SET NAMES utf8mb4;
DELIMITER //
BEGIN NOT ATOMIC
    DECLARE shoe_id BIGINT UNSIGNED;
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
        ROLLBACK;
        RESIGNAL;
    END;
    START TRANSACTION;
    SELECT id INTO shoe_id FROM item WHERE item_type_id=4 AND name='New_Shoe_02'
        AND is_default=1 AND is_free=1 AND point=0 AND is_active=1;
    IF shoe_id IS NULL THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Register the default shoe first';
    END IF;
    -- Serialize with purchases and avatar changes. Only run in the pre-release maintenance window.
    SELECT COUNT(*) INTO @eligible FROM user WHERE is_enabled=1 AND is_deleted=0 FOR UPDATE;
    INSERT INTO user_item(user_id,item_id,is_enabled,is_expired)
    SELECT u.id,shoe_id,1,0 FROM user u WHERE u.is_enabled=1 AND u.is_deleted=0
        AND NOT EXISTS (SELECT 1 FROM user_item ui WHERE ui.user_id=u.id AND ui.item_id=shoe_id
            AND ui.is_enabled=1 AND ui.is_expired=0 AND (ui.expire_datetime IS NULL OR ui.expire_datetime>CURRENT_TIMESTAMP))
    RETURNING user_id,id AS granted_ownership;
    INSERT INTO avatar_user_item(avatar_id,user_item_id)
    SELECT a.id,MIN(ui.id) FROM avatar a JOIN user u ON u.id=a.user_id
        JOIN user_item ui ON ui.user_id=u.id AND ui.item_id=shoe_id
    WHERE u.is_enabled=1 AND u.is_deleted=0 AND ui.is_enabled=1 AND ui.is_expired=0
        AND (ui.expire_datetime IS NULL OR ui.expire_datetime>CURRENT_TIMESTAMP)
        AND NOT EXISTS (SELECT 1 FROM avatar_user_item au JOIN user_item other ON other.id=au.user_item_id
            JOIN item i ON i.id=other.item_id WHERE au.avatar_id=a.id AND i.item_type_id=4)
    GROUP BY a.id
    RETURNING avatar_id,user_item_id AS equipped_ownership;
    COMMIT;
END//
DELIMITER ;
