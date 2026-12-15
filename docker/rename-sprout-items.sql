-- Local MariaDB only. Run via mariadb CLI after backing up item_translation.
SET NAMES utf8mb4;
DELIMITER //
BEGIN NOT ATOMIC
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
        ROLLBACK;
        RESIGNAL;
    END;
    START TRANSACTION;
    FOR label IN (
        SELECT 'HAIR' AS part, 'Normal_Hair9' AS resource_key, 28 AS num, 'ko' AS lang, '기본 숏컷' AS previous_name, '새싹 숏컷' AS new_name
        UNION ALL SELECT 'HAIR', 'Normal_Hair9', 28, 'ja', 'ベーシックショート', '芽吹きショート'
        UNION ALL SELECT 'CLOTH', 'New_Cloth_10', 10, 'ko', '그린 배색 티셔츠', '화이트 티셔츠'
        UNION ALL SELECT 'CLOTH', 'New_Cloth_10', 10, 'ja', '緑の切り替えTシャツ', 'ホワイトTシャツ'
        UNION ALL SELECT 'PANT', 'New_Pant_02', 2, 'ko', '다크 브라운 팬츠', '네이비 반바지'
        UNION ALL SELECT 'PANT', 'New_Pant_02', 2, 'ja', 'ダークブラウンパンツ', 'ネイビーのショートパンツ'
        UNION ALL SELECT 'PANT', 'New_Pant_06', 6, 'ko', '오렌지 팬츠', '오렌지 반바지'
        UNION ALL SELECT 'PANT', 'New_Pant_06', 6, 'ja', 'オレンジパンツ', 'オレンジのショートパンツ'
    ) DO
        UPDATE item_translation tr
        JOIN item i ON i.id = tr.item_id
        JOIN item_type t ON t.id = i.item_type_id
        JOIN language l ON l.id = tr.language_id
        SET tr.display_name = label.new_name
        WHERE t.name = label.part AND i.name = label.resource_key AND i.catalog_no = label.num
          AND l.code = label.lang AND BINARY tr.display_name = BINARY label.previous_name;
        IF ROW_COUNT() <> 1 THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Expected exactly one original translation for each item and language';
        END IF;
    END FOR;
    COMMIT;
END//
DELIMITER ;
