-- Local MariaDB only, after V1.13.2. Run once via the mariadb CLI in a new session.
-- Stop on a changed fixture or a repeat run. No ownership or default grants.
SET NAMES utf8mb4;
DELIMITER //
BEGIN NOT ATOMIC
    DECLARE hr, cl, pt INT;
    DECLARE new_id BIGINT UNSIGNED;
    DECLARE has_purchase_method BOOLEAN;
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
        ROLLBACK;
        RESIGNAL;
    END;

    START TRANSACTION;
    SELECT EXISTS (SELECT 1 FROM information_schema.columns
                   WHERE table_schema = DATABASE() AND table_name = 'item' AND column_name = 'purchase_method')
        INTO has_purchase_method;
    SELECT last_catalog_no INTO hr FROM item_type WHERE catalog_code = 'HR' AND name = 'HAIR' FOR UPDATE;
    SELECT last_catalog_no INTO cl FROM item_type WHERE catalog_code = 'CL' AND name = 'CLOTH' FOR UPDATE;
    SELECT last_catalog_no INTO pt FROM item_type WHERE catalog_code = 'PT' AND name = 'PANT' FOR UPDATE;
    -- The store collection reserves higher catalog numbers independently of this fixture.
    IF hr = 39 AND cl = 21 AND pt = 19 THEN
        SET hr = 32, cl = 13, pt = 12;
    END IF;
    IF NOT (hr <=> 32 AND cl <=> 13 AND pt <=> 12)
        OR (SELECT COUNT(*) FROM item WHERE item_type_id BETWEEN 1 AND 3
            AND catalog_no <= CASE item_type_id WHEN 1 THEN 37 WHEN 2 THEN 18 ELSE 16 END) <> 56
        OR (SELECT COUNT(*) FROM language WHERE code IN ('ko', 'ja') AND is_enabled = 1) <> 2 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Expected the original local V1.13.2 catalog';
    END IF;

    FOR product IN (
        SELECT 'Hair' AS part, 'solar-hair' AS resource_key, 'LEGENDARY' AS grade, '태양 날개 숏컷' AS ko, '太陽の翼ショート' AS ja
        UNION ALL SELECT 'Hair', 'aurora-hair', 'EPIC', '극광 포니테일', 'オーロラポニー'
        UNION ALL SELECT 'Hair', 'rally-hair', 'RARE', '랠리 밴드 컷', 'ラリーバンドヘア'
        UNION ALL SELECT 'Hair', 'morning-hair', 'COMMON', '둥근 밤톨 컷', 'まんまる栗ヘア'
        UNION ALL SELECT 'Cloth', 'solar-top', 'LEGENDARY', '일출 레이스 재킷', '朝焼けレースジャケット'
        UNION ALL SELECT 'Cloth', 'aurora-top', 'EPIC', '오로라 아노락', 'オーロラアノラック'
        UNION ALL SELECT 'Cloth', 'rally-top', 'RARE', '센터코트 베스트', 'センターコートベスト'
        UNION ALL SELECT 'Cloth', 'morning-top', 'COMMON', '하늘색 포켓 티', '空色ポケットTシャツ'
        UNION ALL SELECT 'Pant', 'solar-bottom', 'LEGENDARY', '불꽃 질주 타이츠', '炎の疾走タイツ'
        UNION ALL SELECT 'Pant', 'aurora-bottom', 'EPIC', '극야 트레일 팬츠', '極夜のトレイルパンツ'
        UNION ALL SELECT 'Pant', 'rally-bottom', 'RARE', '코트 스플릿 쇼츠', 'コートスプリットショーツ'
        UNION ALL SELECT 'Pant', 'morning-bottom', 'COMMON', '데일리 조거 팬츠', 'デイリージョガーパンツ'
        ORDER BY FIELD(part, 'Hair', 'Cloth', 'Pant'), FIELD(grade, 'LEGENDARY', 'EPIC', 'RARE', 'COMMON')
    ) DO
        IF EXISTS (SELECT 1 FROM item WHERE name = product.resource_key) THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Item key already registered';
        END IF;
        CASE product.part
            WHEN 'Hair' THEN SET hr = hr + 1;
            WHEN 'Cloth' THEN SET cl = cl + 1;
            WHEN 'Pant' THEN SET pt = pt + 1;
        END CASE;
        INSERT INTO item (item_type_id, name, file_path, unity_file_path, point, tier,
                          is_active, is_default, catalog_no, is_free)
        SELECT id, product.resource_key, CONCAT('items/', product.part, '/'),
               CONCAT('Assets/05.Resource/', product.part, '/'), 1000, product.grade,
               1, 0, CASE id WHEN 1 THEN hr WHEN 2 THEN cl ELSE pt END, 0
        FROM item_type WHERE name = UPPER(product.part);
        IF ROW_COUNT() <> 1 THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Expected one item per key';
        END IF;
        SET new_id = LAST_INSERT_ID();
        IF has_purchase_method THEN
            UPDATE item SET purchase_method = 'POINT' WHERE id = new_id AND point > 0 AND is_free = 0;
        END IF;
        INSERT INTO item_translation (item_id, language_id, display_name)
        SELECT new_id, id, IF(code = 'ko', product.ko, product.ja)
        FROM language WHERE code IN ('ko', 'ja') AND is_enabled = 1;
        IF ROW_COUNT() <> 2 THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Expected both ko and ja translations';
        END IF;
    END FOR;
    UPDATE item_type SET last_catalog_no = GREATEST(last_catalog_no, CASE id WHEN 1 THEN hr WHEN 2 THEN cl ELSE pt END)
    WHERE id IN (1,2,3);
    COMMIT;
END//
DELIMITER ;
