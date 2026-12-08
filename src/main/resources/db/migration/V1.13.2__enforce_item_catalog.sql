ALTER TABLE item_type
    MODIFY COLUMN catalog_code CHAR(2) CHARACTER SET ascii COLLATE ascii_bin NOT NULL
        COMMENT '도감 부위 코드';

ALTER TABLE item
    MODIFY COLUMN catalog_no INT UNSIGNED NOT NULL
        COMMENT '부위 내 도감 순번',
    MODIFY COLUMN is_free TINYINT(1) NOT NULL
        COMMENT '무료 지정 여부',
    MODIFY COLUMN tier VARCHAR(16) NOT NULL DEFAULT 'COMMON'
        COMMENT 'COMMON 일반, RARE 희귀, EPIC 영웅, LEGENDARY 전설',
    ADD CONSTRAINT ck__item__tier
        CHECK (BINARY tier IN ('COMMON', 'RARE', 'EPIC', 'LEGENDARY'));
