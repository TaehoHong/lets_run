UPDATE item_type SET catalog_code = 'HR', last_catalog_no = 32 WHERE name = 'HAIR';
UPDATE item_type SET catalog_code = 'CL', last_catalog_no = 13 WHERE name = 'CLOTH';
UPDATE item_type SET catalog_code = 'PT', last_catalog_no = 12 WHERE name = 'PANT';

UPDATE item i
JOIN item_type t ON t.id = i.item_type_id
JOIN (
    SELECT 'HAIR' AS type_name, 'New_Hair_01' AS resource_name, 1 AS seq_no
    UNION ALL SELECT 'HAIR', 'New_Hair_02', 2
    UNION ALL SELECT 'HAIR', 'New_Hair_03', 3
    UNION ALL SELECT 'HAIR', 'New_Hair_04', 4
    UNION ALL SELECT 'HAIR', 'New_Hair_05', 5
    UNION ALL SELECT 'HAIR', 'New_Hair_06', 6
    UNION ALL SELECT 'HAIR', 'New_Hair_07', 7
    UNION ALL SELECT 'HAIR', 'New_Hair_08', 8
    UNION ALL SELECT 'HAIR', 'New_Hair_09', 9
    UNION ALL SELECT 'HAIR', 'New_Hair_10', 10
    UNION ALL SELECT 'HAIR', 'New_Hair_11', 11
    UNION ALL SELECT 'HAIR', 'New_Hair_12', 12
    UNION ALL SELECT 'HAIR', 'New_Hair_13', 13
    UNION ALL SELECT 'HAIR', 'New_Hair_14', 14
    UNION ALL SELECT 'HAIR', 'New_Hair_16', 15
    UNION ALL SELECT 'HAIR', 'New_Hair_17', 16
    UNION ALL SELECT 'HAIR', 'New_Hair_18', 17
    UNION ALL SELECT 'HAIR', 'New_Hair_19', 18
    UNION ALL SELECT 'HAIR', 'New_Hair_20', 19
    UNION ALL SELECT 'HAIR', 'Normal_Hair1', 20
    UNION ALL SELECT 'HAIR', 'Normal_Hair2', 21
    UNION ALL SELECT 'HAIR', 'Normal_Hair3', 22
    UNION ALL SELECT 'HAIR', 'Normal_Hair4', 23
    UNION ALL SELECT 'HAIR', 'Normal_Hair5', 24
    UNION ALL SELECT 'HAIR', 'Normal_Hair6', 25
    UNION ALL SELECT 'HAIR', 'Normal_Hair7', 26
    UNION ALL SELECT 'HAIR', 'Normal_Hair8', 27
    UNION ALL SELECT 'HAIR', 'Normal_Hair9', 28
    UNION ALL SELECT 'HAIR', 'Normal_Hair10', 29
    UNION ALL SELECT 'HAIR', 'Normal_Hair11', 30
    UNION ALL SELECT 'HAIR', 'Normal_Hair12', 31
    UNION ALL SELECT 'HAIR', 'Normal_Hair13', 32
    UNION ALL SELECT 'CLOTH', 'New_Cloth_01', 1
    UNION ALL SELECT 'CLOTH', 'New_Cloth_02', 2
    UNION ALL SELECT 'CLOTH', 'New_Cloth_03', 3
    UNION ALL SELECT 'CLOTH', 'New_Cloth_05', 5
    UNION ALL SELECT 'CLOTH', 'New_Cloth_06', 6
    UNION ALL SELECT 'CLOTH', 'New_Cloth_07', 7
    UNION ALL SELECT 'CLOTH', 'New_Cloth_08', 8
    UNION ALL SELECT 'CLOTH', 'New_Cloth_09', 9
    UNION ALL SELECT 'CLOTH', 'New_Cloth_10', 10
    UNION ALL SELECT 'CLOTH', 'New_Cloth_11', 11
    UNION ALL SELECT 'CLOTH', 'New_Cloth_12', 12
    UNION ALL SELECT 'CLOTH', 'Normal_Cloth1', 13
    UNION ALL SELECT 'PANT', 'New_Pant_01', 1
    UNION ALL SELECT 'PANT', 'New_Pant_02', 2
    UNION ALL SELECT 'PANT', 'New_Pant_03', 3
    UNION ALL SELECT 'PANT', 'New_Pant_04', 4
    UNION ALL SELECT 'PANT', 'New_Pant_05', 5
    UNION ALL SELECT 'PANT', 'New_Pant_06', 6
    UNION ALL SELECT 'PANT', 'New_Pant_07', 7
    UNION ALL SELECT 'PANT', 'New_Pant_08', 8
    UNION ALL SELECT 'PANT', 'New_Pant_09', 9
    UNION ALL SELECT 'PANT', 'New_Pant_10', 10
    UNION ALL SELECT 'PANT', 'New_Pant_11', 11
    UNION ALL SELECT 'PANT', 'New_Pant_12', 12
) src ON src.type_name = t.name AND src.resource_name = i.name
SET i.catalog_no = src.seq_no,
    i.is_free = CASE i.tier WHEN 'FREE' THEN 1 WHEN 'COMMON' THEN 0 END
WHERE i.tier IN ('FREE', 'COMMON');

UPDATE item
SET tier = 'COMMON'
WHERE catalog_no IS NOT NULL AND is_free = 1 AND tier = 'FREE';

INSERT INTO item_translation (item_id, language_id, display_name)
SELECT i.id, lang.id,
       CASE lang.code WHEN 'ko' THEN src.ko_name WHEN 'ja' THEN src.ja_name END
FROM item i
JOIN item_type t ON t.id = i.item_type_id
JOIN (
    SELECT 'HAIR' AS type_name, 'New_Hair_01' AS resource_name, 1 AS seq_no, '리젠트 컷' AS ko_name, 'リーゼント' AS ja_name
    UNION ALL SELECT 'HAIR', 'New_Hair_02', 2, '양갈래 만두머리', 'ツインお団子'
    UNION ALL SELECT 'HAIR', 'New_Hair_03', 3, '일자 단발', 'ぱっつんボブ'
    UNION ALL SELECT 'HAIR', 'New_Hair_04', 4, '사이드뱅 단발', '流し前髪ボブ'
    UNION ALL SELECT 'HAIR', 'New_Hair_05', 5, '헝클어진 숏컷', '無造作ショート'
    UNION ALL SELECT 'HAIR', 'New_Hair_06', 6, '롱 모히칸', 'ロングモヒカン'
    UNION ALL SELECT 'HAIR', 'New_Hair_07', 7, '가르마 단발', 'センター分けボブ'
    UNION ALL SELECT 'HAIR', 'New_Hair_08', 8, '불꽃 머리', '炎ヘア'
    UNION ALL SELECT 'HAIR', 'New_Hair_09', 9, '삐침 단발', '外ハネボブ'
    UNION ALL SELECT 'HAIR', 'New_Hair_10', 10, '사선 앞머리', '斜めバング'
    UNION ALL SELECT 'HAIR', 'New_Hair_11', 11, '레이어드 숏컷', 'レイヤーショート'
    UNION ALL SELECT 'HAIR', 'New_Hair_12', 12, '올림 만두머리', '高めお団子'
    UNION ALL SELECT 'HAIR', 'New_Hair_13', 13, '옆가르마 긴 머리', '横分けロング'
    UNION ALL SELECT 'HAIR', 'New_Hair_14', 14, '라인 투블럭', 'ライン入りツーブロック'
    UNION ALL SELECT 'HAIR', 'New_Hair_16', 15, '광대 머리', 'ピエロヘア'
    UNION ALL SELECT 'HAIR', 'New_Hair_17', 16, '비대칭 숏컷', 'アシメショート'
    UNION ALL SELECT 'HAIR', 'New_Hair_18', 17, '일자 생머리', 'ストレートロング'
    UNION ALL SELECT 'HAIR', 'New_Hair_19', 18, '쉼표 앞머리', 'コンマバング'
    UNION ALL SELECT 'HAIR', 'New_Hair_20', 19, '긴 옆머리 단발', 'サイド長めボブ'
    UNION ALL SELECT 'HAIR', 'Normal_Hair1', 20, '웨이브 롱헤어', 'ウェーブロング'
    UNION ALL SELECT 'HAIR', 'Normal_Hair2', 21, '모히칸', 'モヒカン'
    UNION ALL SELECT 'HAIR', 'Normal_Hair3', 22, '몽글 곱슬머리', 'ふわふわカール'
    UNION ALL SELECT 'HAIR', 'Normal_Hair4', 23, '뱅 헤어', 'ぱっつんヘア'
    UNION ALL SELECT 'HAIR', 'Normal_Hair5', 24, '커튼 앞머리', 'カーテンバング'
    UNION ALL SELECT 'HAIR', 'Normal_Hair6', 25, '옆가르마 숏컷', '横分けショート'
    UNION ALL SELECT 'HAIR', 'Normal_Hair7', 26, '스파이크 컷', 'スパイキーショート'
    UNION ALL SELECT 'HAIR', 'Normal_Hair8', 27, '각진 숏컷', 'スクエアカット'
    UNION ALL SELECT 'HAIR', 'Normal_Hair9', 28, '기본 숏컷', 'ベーシックショート'
    UNION ALL SELECT 'HAIR', 'Normal_Hair10', 29, '일자 투블럭', 'ぱっつんツーブロック'
    UNION ALL SELECT 'HAIR', 'Normal_Hair11', 30, '고양이귀 머리', '猫耳ヘア'
    UNION ALL SELECT 'HAIR', 'Normal_Hair12', 31, '삐죽 앞머리', 'ハネ前髪'
    UNION ALL SELECT 'HAIR', 'Normal_Hair13', 32, '샤기컷', 'シャギーカット'
    UNION ALL SELECT 'CLOTH', 'New_Cloth_01', 1, '네이비 티셔츠', 'ネイビーTシャツ'
    UNION ALL SELECT 'CLOTH', 'New_Cloth_02', 2, '레드 배색 티셔츠', '赤の切り替えTシャツ'
    UNION ALL SELECT 'CLOTH', 'New_Cloth_03', 3, '블루 라인 티셔츠', 'ブルーラインTシャツ'
    UNION ALL SELECT 'CLOTH', 'New_Cloth_05', 5, '베이지 조끼', 'ベージュベスト'
    UNION ALL SELECT 'CLOTH', 'New_Cloth_06', 6, '스카이 티셔츠', '空色Tシャツ'
    UNION ALL SELECT 'CLOTH', 'New_Cloth_07', 7, '오렌지 배색 티셔츠', 'オレンジの切り替えTシャツ'
    UNION ALL SELECT 'CLOTH', 'New_Cloth_08', 8, '그린 칼라 셔츠', '緑の襟付きシャツ'
    UNION ALL SELECT 'CLOTH', 'New_Cloth_09', 9, '오렌지 줄무늬 티셔츠', 'オレンジのボーダーTシャツ'
    UNION ALL SELECT 'CLOTH', 'New_Cloth_10', 10, '그린 배색 티셔츠', '緑の切り替えTシャツ'
    UNION ALL SELECT 'CLOTH', 'New_Cloth_11', 11, '브라운 배색 셔츠', '茶色の切り替えシャツ'
    UNION ALL SELECT 'CLOTH', 'New_Cloth_12', 12, '퍼플 라인 티셔츠', 'パープルラインTシャツ'
    UNION ALL SELECT 'CLOTH', 'Normal_Cloth1', 13, '브라운 조끼', 'ブラウンベスト'
    UNION ALL SELECT 'PANT', 'New_Pant_01', 1, '차콜 팬츠', 'チャコールパンツ'
    UNION ALL SELECT 'PANT', 'New_Pant_02', 2, '다크 브라운 팬츠', 'ダークブラウンパンツ'
    UNION ALL SELECT 'PANT', 'New_Pant_03', 3, '블루 팬츠', 'ブルーパンツ'
    UNION ALL SELECT 'PANT', 'New_Pant_04', 4, '네이비 팬츠', 'ネイビーパンツ'
    UNION ALL SELECT 'PANT', 'New_Pant_05', 5, '스카이 팬츠', '空色パンツ'
    UNION ALL SELECT 'PANT', 'New_Pant_06', 6, '오렌지 팬츠', 'オレンジパンツ'
    UNION ALL SELECT 'PANT', 'New_Pant_07', 7, '레드 팬츠', 'レッドパンツ'
    UNION ALL SELECT 'PANT', 'New_Pant_08', 8, '화이트 팬츠', 'ホワイトパンツ'
    UNION ALL SELECT 'PANT', 'New_Pant_09', 9, '그린 팬츠', 'グリーンパンツ'
    UNION ALL SELECT 'PANT', 'New_Pant_10', 10, '레드 숏팬츠', '赤のショートパンツ'
    UNION ALL SELECT 'PANT', 'New_Pant_11', 11, '브라운 팬츠', 'ブラウンパンツ'
    UNION ALL SELECT 'PANT', 'New_Pant_12', 12, '퍼플 팬츠', 'パープルパンツ'
) src ON src.type_name = t.name AND src.resource_name = i.name AND src.seq_no = i.catalog_no
JOIN language lang ON lang.code IN ('ko', 'ja');
