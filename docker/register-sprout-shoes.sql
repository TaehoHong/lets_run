-- Local MariaDB CLI only. Back up item_type, item and item_translation before use.
-- Accept the original 56, the 68-item preview, or an exact replay of the split catalog.
SET NAMES utf8mb4 COLLATE utf8mb4_unicode_ci;
DELIMITER //
BEGIN NOT ATOMIC
    DECLARE initial_count, hr, cl, pt INT;
    DECLARE product_id BIGINT UNSIGNED;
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
    SELECT last_catalog_no INTO hr FROM item_type WHERE id=1 AND name='HAIR' AND catalog_code='HR' FOR UPDATE;
    SELECT last_catalog_no INTO cl FROM item_type WHERE id=2 AND name='CLOTH' AND catalog_code='CL' FOR UPDATE;
    SELECT last_catalog_no INTO pt FROM item_type WHERE id=3 AND name='PANT' AND catalog_code='PT' FOR UPDATE;
    -- Count only the original slots when the store collection was installed first.
    IF hr = 39 AND cl = 21 AND pt = 19 THEN
        SELECT MAX(IF(item_type_id=1, catalog_no, NULL)), MAX(IF(item_type_id=2, catalog_no, NULL)),
               MAX(IF(item_type_id=3, catalog_no, NULL))
        INTO hr, cl, pt FROM item WHERE item_type_id BETWEEN 1 AND 3
            AND catalog_no <= CASE item_type_id WHEN 1 THEN 37 WHEN 2 THEN 18 ELSE 16 END;
    END IF;
    SELECT COUNT(*) INTO initial_count FROM item WHERE item_type_id BETWEEN 1 AND 4
        AND catalog_no <= CASE item_type_id WHEN 1 THEN 37 WHEN 2 THEN 18 ELSE 16 END;
    IF hr IS NULL OR cl IS NULL OR pt IS NULL OR NOT (
        (initial_count=56 AND hr=32 AND cl=13 AND pt=12) OR
        (initial_count=68 AND hr=36 AND cl=17 AND pt=16) OR
        (initial_count=86 AND hr=37 AND cl=18 AND pt=16)
    ) OR (SELECT COUNT(*) FROM language WHERE code IN ('ko','ja') AND is_enabled=1) <> 2 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Unexpected catalog revision or languages';
    END IF;
    IF initial_count < 86 AND NOT EXISTS (SELECT 1 FROM item_type WHERE id=4) THEN
        IF EXISTS (SELECT 1 FROM item_type WHERE id=4 OR name='SHOE' OR catalog_code='SH') THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Shoe slot already allocated';
        END IF;
        INSERT INTO item_type(id,name,catalog_code,last_catalog_no) VALUES(4,'SHOE','SH',16);
    ELSEIF NOT EXISTS (SELECT 1 FROM item_type WHERE id=4 AND name='SHOE' AND catalog_code='SH' AND last_catalog_no IN (16,19)) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Invalid shoe slot';
    END IF;
    -- Keep existing IDs, free flags and names. Only four legacy labels need corrections.
    FOR product IN (
        SELECT 'New_Hair_01' AS resource_key, 'Hair' AS part, 1 AS type_id, 1 AS num, 'RARE' AS grade, 0 AS cost, 1 AS free_item, 56 AS introduced, NULL AS ko, NULL AS ja
        UNION ALL SELECT 'New_Hair_02', 'Hair', 1, 2, 'RARE', 2000, 0, 56, NULL, NULL
        UNION ALL SELECT 'New_Hair_03', 'Hair', 1, 3, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'New_Hair_04', 'Hair', 1, 4, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'New_Hair_05', 'Hair', 1, 5, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'New_Hair_06', 'Hair', 1, 6, 'RARE', 2000, 0, 56, NULL, NULL
        UNION ALL SELECT 'New_Hair_07', 'Hair', 1, 7, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'New_Hair_08', 'Hair', 1, 8, 'RARE', 0, 1, 56, NULL, NULL
        UNION ALL SELECT 'New_Hair_09', 'Hair', 1, 9, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'New_Hair_10', 'Hair', 1, 10, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'New_Hair_11', 'Hair', 1, 11, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'New_Hair_12', 'Hair', 1, 12, 'RARE', 0, 1, 56, NULL, NULL
        UNION ALL SELECT 'New_Hair_13', 'Hair', 1, 13, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'New_Hair_14', 'Hair', 1, 14, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'New_Hair_16', 'Hair', 1, 15, 'RARE', 2000, 0, 56, NULL, NULL
        UNION ALL SELECT 'New_Hair_17', 'Hair', 1, 16, 'RARE', 2000, 0, 56, NULL, NULL
        UNION ALL SELECT 'New_Hair_18', 'Hair', 1, 17, 'COMMON', 0, 1, 56, NULL, NULL
        UNION ALL SELECT 'New_Hair_19', 'Hair', 1, 18, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'New_Hair_20', 'Hair', 1, 19, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'Normal_Hair1', 'Hair', 1, 20, 'COMMON', 0, 1, 56, NULL, NULL
        UNION ALL SELECT 'Normal_Hair2', 'Hair', 1, 21, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'Normal_Hair3', 'Hair', 1, 22, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'Normal_Hair4', 'Hair', 1, 23, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'Normal_Hair5', 'Hair', 1, 24, 'COMMON', 0, 1, 56, NULL, NULL
        UNION ALL SELECT 'Normal_Hair6', 'Hair', 1, 25, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'Normal_Hair7', 'Hair', 1, 26, 'RARE', 2000, 0, 56, NULL, NULL
        UNION ALL SELECT 'Normal_Hair8', 'Hair', 1, 27, 'COMMON', 0, 1, 56, NULL, NULL
        UNION ALL SELECT 'Normal_Hair9', 'Hair', 1, 28, 'COMMON', 0, 1, 56, '새싹 숏컷', '芽吹きショート'
        UNION ALL SELECT 'Normal_Hair10', 'Hair', 1, 29, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'Normal_Hair11', 'Hair', 1, 30, 'EPIC', 4000, 0, 56, NULL, NULL
        UNION ALL SELECT 'Normal_Hair12', 'Hair', 1, 31, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'Normal_Hair13', 'Hair', 1, 32, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'solar-hair', 'Hair', 1, 33, 'LEGENDARY', 8000, 0, 68, '태양 날개 숏컷', '太陽の翼ショート'
        UNION ALL SELECT 'aurora-hair', 'Hair', 1, 34, 'EPIC', 4000, 0, 68, '극광 포니테일', 'オーロラポニー'
        UNION ALL SELECT 'rally-hair', 'Hair', 1, 35, 'RARE', 2000, 0, 68, '랠리 밴드 컷', 'ラリーバンドヘア'
        UNION ALL SELECT 'morning-hair', 'Hair', 1, 36, 'COMMON', 1000, 0, 68, '둥근 밤톨 컷', 'まんまる栗ヘア'
        UNION ALL SELECT 'New_Hair_15', 'Hair', 1, 37, 'RARE', 2000, 0, 86, '볼륨 포마드', 'ボリュームポンパドール'
        UNION ALL SELECT 'New_Cloth_01', 'Cloth', 2, 1, 'COMMON', 0, 1, 56, NULL, NULL
        UNION ALL SELECT 'New_Cloth_02', 'Cloth', 2, 2, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'New_Cloth_03', 'Cloth', 2, 3, 'COMMON', 0, 1, 56, NULL, NULL
        UNION ALL SELECT 'New_Cloth_05', 'Cloth', 2, 5, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'New_Cloth_06', 'Cloth', 2, 6, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'New_Cloth_07', 'Cloth', 2, 7, 'RARE', 2000, 0, 56, NULL, NULL
        UNION ALL SELECT 'New_Cloth_08', 'Cloth', 2, 8, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'New_Cloth_09', 'Cloth', 2, 9, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'New_Cloth_10', 'Cloth', 2, 10, 'COMMON', 0, 1, 56, '화이트 티셔츠', 'ホワイトTシャツ'
        UNION ALL SELECT 'New_Cloth_11', 'Cloth', 2, 11, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'New_Cloth_12', 'Cloth', 2, 12, 'RARE', 0, 1, 56, NULL, NULL
        UNION ALL SELECT 'Normal_Cloth1', 'Cloth', 2, 13, 'COMMON', 0, 1, 56, NULL, NULL
        UNION ALL SELECT 'solar-top', 'Cloth', 2, 14, 'LEGENDARY', 8000, 0, 68, '일출 레이스 재킷', '朝焼けレースジャケット'
        UNION ALL SELECT 'aurora-top', 'Cloth', 2, 15, 'EPIC', 4000, 0, 68, '오로라 아노락', 'オーロラアノラック'
        UNION ALL SELECT 'rally-top', 'Cloth', 2, 16, 'RARE', 2000, 0, 68, '센터코트 베스트', 'センターコートベスト'
        UNION ALL SELECT 'morning-top', 'Cloth', 2, 17, 'COMMON', 1000, 0, 68, '하늘색 포켓 티', '空色ポケットTシャツ'
        UNION ALL SELECT 'New_Cloth_04', 'Cloth', 2, 18, 'RARE', 2000, 0, 86, '트랙 싱글렛', 'トラックシングレット'
        UNION ALL SELECT 'New_Pant_01', 'Pant', 3, 1, 'COMMON', 0, 1, 56, NULL, NULL
        UNION ALL SELECT 'New_Pant_02', 'Pant', 3, 2, 'COMMON', 0, 1, 56, '네이비 반바지', 'ネイビーのショートパンツ'
        UNION ALL SELECT 'New_Pant_03', 'Pant', 3, 3, 'RARE', 0, 1, 56, NULL, NULL
        UNION ALL SELECT 'New_Pant_04', 'Pant', 3, 4, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'New_Pant_05', 'Pant', 3, 5, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'New_Pant_06', 'Pant', 3, 6, 'COMMON', 1000, 0, 56, '오렌지 반바지', 'オレンジパンツ'
        UNION ALL SELECT 'New_Pant_07', 'Pant', 3, 7, 'COMMON', 0, 1, 56, NULL, NULL
        UNION ALL SELECT 'New_Pant_08', 'Pant', 3, 8, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'New_Pant_09', 'Pant', 3, 9, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'New_Pant_10', 'Pant', 3, 10, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'New_Pant_11', 'Pant', 3, 11, 'COMMON', 1000, 0, 56, NULL, NULL
        UNION ALL SELECT 'New_Pant_12', 'Pant', 3, 12, 'RARE', 0, 1, 56, NULL, NULL
        UNION ALL SELECT 'solar-bottom', 'Pant', 3, 13, 'LEGENDARY', 8000, 0, 68, '불꽃 질주 타이츠', '炎の疾走タイツ'
        UNION ALL SELECT 'aurora-bottom', 'Pant', 3, 14, 'EPIC', 4000, 0, 68, '극야 트레일 팬츠', '極夜のトレイルパンツ'
        UNION ALL SELECT 'rally-bottom', 'Pant', 3, 15, 'RARE', 2000, 0, 68, '코트 스플릿 쇼츠', 'コートスプリットショーツ'
        UNION ALL SELECT 'morning-bottom', 'Pant', 3, 16, 'COMMON', 1000, 0, 68, '데일리 조거 팬츠', 'デイリージョガーパンツ'
        UNION ALL SELECT 'New_Shoe_01', 'Shoe', 4, 1, 'RARE', 1000, 0, 86, '라임 트레일', 'ライムトレイル'
        UNION ALL SELECT 'New_Shoe_02', 'Shoe', 4, 2, 'COMMON', 0, 1, 86, '새싹 러너', '若葉ランナー'
        UNION ALL SELECT 'New_Shoe_03', 'Shoe', 4, 3, 'COMMON', 500, 0, 86, '웨이브 블루', 'ウェーブブルー'
        UNION ALL SELECT 'New_Shoe_04', 'Shoe', 4, 4, 'COMMON', 500, 0, 86, '미드나잇', 'ミッドナイト'
        UNION ALL SELECT 'New_Shoe_05', 'Shoe', 4, 5, 'COMMON', 500, 0, 86, '코발트 플랫', 'コバルトフラット'
        UNION ALL SELECT 'New_Shoe_06', 'Shoe', 4, 6, 'COMMON', 500, 0, 86, '오렌지 스피드', 'オレンジスピード'
        UNION ALL SELECT 'New_Shoe_07', 'Shoe', 4, 7, 'COMMON', 500, 0, 86, '레드 스프린트', 'レッドスプリント'
        UNION ALL SELECT 'New_Shoe_08', 'Shoe', 4, 8, 'COMMON', 500, 0, 86, '블루 리프', 'ブルーリーフ'
        UNION ALL SELECT 'New_Shoe_09', 'Shoe', 4, 9, 'RARE', 1000, 0, 86, '그린 하이탑', 'グリーンハイカット'
        UNION ALL SELECT 'New_Shoe_10', 'Shoe', 4, 10, 'COMMON', 500, 0, 86, '체리 플랫', 'チェリーフラット'
        UNION ALL SELECT 'New_Shoe_11', 'Shoe', 4, 11, 'RARE', 1000, 0, 86, '모카 트레일', 'モカトレイル'
        UNION ALL SELECT 'New_Shoe_12', 'Shoe', 4, 12, 'COMMON', 500, 0, 86, '라일락 러너', 'ライラックランナー'
        UNION ALL SELECT 'solar-shoes', 'Shoe', 4, 13, 'LEGENDARY', 4000, 0, 86, '태양 불꽃', '太陽の炎'
        UNION ALL SELECT 'aurora-shoes', 'Shoe', 4, 14, 'EPIC', 2000, 0, 86, '극광 트레일', 'オーロラトレイル'
        UNION ALL SELECT 'rally-shoes', 'Shoe', 4, 15, 'RARE', 1000, 0, 86, '랠리 코트', 'ラリーコート'
        UNION ALL SELECT 'morning-shoes', 'Shoe', 4, 16, 'COMMON', 500, 0, 86, '크림 조거', 'クリームジョガー'
    ) DO
        IF product.introduced > initial_count THEN
            IF EXISTS (SELECT 1 FROM item WHERE BINARY name=product.resource_key) THEN
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Duplicate resource';
            END IF;
            INSERT INTO item(item_type_id,name,file_path,unity_file_path,point,tier,is_active,is_default,catalog_no,is_free)
            VALUES(product.type_id,product.resource_key,CONCAT('items/',product.part,'/'),
                   CONCAT('Assets/05.Resource/',product.part,'/'),product.cost,product.grade,1,
                   product.resource_key='New_Shoe_02',product.num,product.free_item);
            SET product_id=LAST_INSERT_ID();
            IF has_purchase_method THEN
                UPDATE item SET purchase_method = 'POINT' WHERE id = product_id AND point > 0 AND is_free = 0;
            END IF;
            INSERT INTO item_translation(item_id,language_id,display_name)
            SELECT product_id,id,IF(code='ko',product.ko,product.ja) FROM language WHERE code IN ('ko','ja');
        ELSE
            SET product_id=NULL;
            SELECT id INTO product_id FROM item WHERE BINARY name=product.resource_key AND item_type_id=product.type_id
                AND catalog_no=product.num AND is_active=1 AND is_free=product.free_item
                AND is_default=(product.resource_key IN ('Normal_Hair9','New_Cloth_10','New_Pant_02','New_Shoe_02'))
                AND BINARY tier=IF(initial_count<86 AND product.introduced=56,'COMMON',product.grade)
                AND point=IF(initial_count<86,IF(product.free_item=1,0,1000),product.cost) FOR UPDATE;
            IF product_id IS NULL THEN
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Unexpected slot, status, tier or price';
            END IF;
            IF initial_count<86 THEN
                UPDATE item SET tier=product.grade,point=product.cost WHERE id=product_id;
                IF product.introduced=56 AND product.ko IS NOT NULL THEN
                    UPDATE item_translation tr JOIN language l ON l.id=tr.language_id
                    SET tr.display_name=IF(l.code='ko',product.ko,product.ja)
                    WHERE tr.item_id=product_id AND l.code IN ('ko','ja');
                END IF;
            END IF;
        END IF;
        IF (SELECT COUNT(*) FROM item_translation tr JOIN language l ON l.id=tr.language_id
            WHERE tr.item_id=product_id AND l.code IN ('ko','ja') AND tr.display_name<>''
            AND (product.ko IS NULL OR BINARY tr.display_name=IF(l.code='ko',product.ko,product.ja))) <> 2 THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Missing or inconsistent translations';
        END IF;
    END FOR;
    UPDATE item_type SET last_catalog_no=GREATEST(last_catalog_no, CASE id WHEN 1 THEN 37 WHEN 2 THEN 18 ELSE 16 END) WHERE id IN (1,2,3);
    IF (SELECT COUNT(*) FROM item WHERE item_type_id BETWEEN 1 AND 4
        AND catalog_no <= CASE item_type_id WHEN 1 THEN 37 WHEN 2 THEN 18 ELSE 16 END)<>86 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Expected 86 items';
    END IF;
    COMMIT;
END//
DELIMITER ;
