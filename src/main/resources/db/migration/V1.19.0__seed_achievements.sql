-- 거리 목표는 미터로 저장한다. display_order는 분류 안의 단계다.
INSERT INTO achievement_category (id, name, description, display_order) VALUES
    (11, 'WEEKLY_STREAK', '연속 러닝: 매주 이어 달린 주 수', 4);

UPDATE achievement_category
SET display_order = CASE name
    WHEN 'RUNNING_DISTANCE' THEN 1
    WHEN 'RUNNING_COUNT' THEN 2
    WHEN 'RUNNING_SINGLE' THEN 3
    WHEN 'WEEKLY_STREAK' THEN 4
    WHEN 'SHOE' THEN 5
    WHEN 'AVATAR_ITEM' THEN 6
    WHEN 'LEAGUE_PROMOTION' THEN 7
    WHEN 'LEAGUE_PODIUM' THEN 8
    WHEN 'LEAGUE_CHAMPION' THEN 9
    WHEN 'LEAGUE_REBIRTH' THEN 10
    WHEN 'ACHIEVEMENT_META' THEN 11
    ELSE display_order
END;

ALTER TABLE achievement
    ADD CONSTRAINT uk__achievement__category_goal UNIQUE (category_id, goal_value);

INSERT INTO achievement (category_id, name, description, goal_value, reward_point, display_order) VALUES
    (1, '러닝 거리 I', '누적 100km', 100000, 200, 1),
    (1, '러닝 거리 II', '누적 500km', 500000, 1000, 2),
    (1, '러닝 거리 III', '누적 1,000km', 1000000, 2000, 3),
    (1, '러닝 거리 IV', '누적 2,000km', 2000000, 3500, 4),
    (1, '러닝 거리 V', '누적 3,000km', 3000000, 5000, 5),
    (1, '러닝 거리 VI', '누적 5,000km', 5000000, 5000, 6),
    (2, '러닝 횟수 I', '1회 러닝', 1, 100, 1),
    (2, '러닝 횟수 II', '10회 러닝', 10, 200, 2),
    (2, '러닝 횟수 III', '50회 러닝', 50, 500, 3),
    (2, '러닝 횟수 IV', '100회 러닝', 100, 1000, 4),
    (2, '러닝 횟수 V', '300회 러닝', 300, 2000, 5),
    (2, '러닝 횟수 VI', '500회 러닝', 500, 3500, 6),
    (3, '러닝 기록 I', '한 번에 3km', 3000, 200, 1),
    (3, '러닝 기록 II', '한 번에 5km', 5000, 500, 2),
    (3, '러닝 기록 III', '한 번에 10km', 10000, 1000, 3),
    (3, '러닝 기록 IV', '한 번에 15km', 15000, 2000, 4),
    (3, '러닝 기록 V', '한 번에 21km', 21000, 3500, 5),
    (3, '러닝 기록 VI', '한 번에 42km', 42000, 5000, 6),
    (11, '연속 러닝 I', '4주 연속 러닝', 4, 200, 1),
    (11, '연속 러닝 II', '12주 연속 러닝', 12, 1000, 2),
    (11, '연속 러닝 III', '26주 연속 러닝', 26, 2000, 3),
    (11, '연속 러닝 IV', '52주 연속 러닝', 52, 5000, 4),
    (4, '신발 I', '1켤레로 러닝', 1, 100, 1),
    (4, '신발 II', '3켤레로 러닝', 3, 200, 2),
    (4, '신발 III', '5켤레로 러닝', 5, 500, 3),
    (4, '신발 IV', '10켤레로 러닝', 10, 1000, 4),
    (5, '아바타 I', '아이템 1개 구매', 1, 100, 1),
    (5, '아바타 II', '아이템 5개 구매', 5, 200, 2),
    (5, '아바타 III', '아이템 10개 구매', 10, 500, 3),
    (5, '아바타 IV', '아이템 15개 구매', 15, 1000, 4),
    (5, '아바타 V', '아이템 20개 구매', 20, 2000, 5),
    (6, '승급 I', '1회 승급', 1, 500, 1),
    (6, '승급 II', '5회 승급', 5, 1000, 2),
    (6, '승급 III', '10회 승급', 10, 2000, 3),
    (6, '승급 IV', '20회 승급', 20, 3500, 4),
    (6, '승급 V', '50회 승급', 50, 5000, 5),
    (8, '포디움 I', '3위 이내 3회', 3, 1000, 1),
    (8, '포디움 II', '3위 이내 10회', 10, 2000, 2),
    (8, '포디움 III', '3위 이내 30회', 30, 3500, 3),
    (8, '포디움 IV', '3위 이내 50회', 50, 5000, 4),
    (9, '챔피언 I', '1위 1회', 1, 2000, 1),
    (9, '챔피언 II', '1위 5회', 5, 3500, 2),
    (9, '챔피언 III', '1위 10회', 10, 5000, 3),
    (7, '환생 I', '1회 환생', 1, 2000, 1),
    (7, '환생 II', '3회 환생', 3, 3500, 2),
    (7, '환생 III', '6회 환생', 6, 3500, 3),
    (7, '환생 IV', '10회 환생', 10, 5000, 4),
    (7, '환생 V', '20회 환생', 20, 5000, 5),
    (7, '환생 VI', '35회 환생', 35, 5000, 6),
    (7, '환생 VII', '50회 환생', 50, 5000, 7),
    (10, '업적 달성 I', '업적 1개 달성', 1, 100, 1),
    (10, '업적 달성 II', '업적 5개 달성', 5, 200, 2),
    (10, '업적 달성 III', '업적 10개 달성', 10, 500, 3),
    (10, '업적 달성 IV', '업적 20개 달성', 20, 1000, 4),
    (10, '업적 달성 V', '업적 30개 달성', 30, 2000, 5),
    (10, '업적 달성 VI', '업적 40개 달성', 40, 3500, 6),
    (10, '업적 달성 VII', '업적 50개 달성', 50, 5000, 7);

CREATE TABLE title_requirement (
    title_id        BIGINT UNSIGNED     NOT NULL COMMENT '칭호 ID',
    achievement_id  BIGINT UNSIGNED     NOT NULL COMMENT '칭호를 받으려면 달성해야 하는 업적 ID',
    PRIMARY KEY (title_id, achievement_id),
    CONSTRAINT fk__title_requirement__title_id FOREIGN KEY (title_id) REFERENCES title (id),
    CONSTRAINT fk__title_requirement__achievement_id FOREIGN KEY (achievement_id) REFERENCES achievement (id)
) COMMENT '칭호 획득 조건. 모든 업적을 달성하면 칭호를 받는다';

INSERT INTO title (name, description, display_order) VALUES
    ('새싹 러너', '첫 러닝', 1),
    ('작심삼일 탈출', '4주 연속 러닝', 2),
    ('한강 단골', '누적 100km', 3),
    ('진짜 마라토너', '한 번에 42km', 4),
    ('태호군의 라이벌', '누적 3,000km', 5),
    ('걸어서 지구 반바퀴', '누적 5,000km', 6),
    ('승급 달인', '50회 승급', 7),
    ('포디움 수집가', '3위 이내 50회', 8),
    ('10회 챔피언', '1위 10회', 9),
    ('10회 환생러너', '10회 환생', 10),
    ('환생 전문가', '50회 환생', 11),
    ('기록 달성왕', '러닝 기록 업적 모두 달성', 12),
    ('꾸준함의 끝판왕', '러닝 횟수 업적 모두 달성', 13),
    ('다리가 안 아파요', '러닝 거리 업적 모두 달성', 14),
    ('리그 마스터', '리그 업적 모두 달성', 15),
    ('달려라 마스터', '모든 업적 달성', 16);

INSERT INTO title_requirement (title_id, achievement_id)
SELECT t.id, a.id
FROM title t
JOIN achievement a ON CASE t.name
    WHEN '새싹 러너' THEN category_id = 2 AND goal_value = 1
    WHEN '작심삼일 탈출' THEN category_id = 11 AND goal_value = 4
    WHEN '한강 단골' THEN category_id = 1 AND goal_value = 100000
    WHEN '진짜 마라토너' THEN category_id = 3 AND goal_value = 42000
    WHEN '태호군의 라이벌' THEN category_id = 1 AND goal_value = 3000000
    WHEN '걸어서 지구 반바퀴' THEN category_id = 1 AND goal_value = 5000000
    WHEN '승급 달인' THEN category_id = 6 AND goal_value = 50
    WHEN '포디움 수집가' THEN category_id = 8 AND goal_value = 50
    WHEN '10회 챔피언' THEN category_id = 9 AND goal_value = 10
    WHEN '10회 환생러너' THEN category_id = 7 AND goal_value = 10
    WHEN '환생 전문가' THEN category_id = 7 AND goal_value = 50
    WHEN '기록 달성왕' THEN category_id = 3
    WHEN '꾸준함의 끝판왕' THEN category_id = 2
    WHEN '다리가 안 아파요' THEN category_id = 1
    WHEN '리그 마스터' THEN category_id IN (6, 7, 8, 9)
    WHEN '달려라 마스터' THEN category_id = 10 AND goal_value = 50
    ELSE FALSE
END;
