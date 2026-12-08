ALTER TABLE item_type
    ADD COLUMN catalog_code CHAR(2) CHARACTER SET ascii COLLATE ascii_bin NULL
        COMMENT '도감 부위 코드',
    ADD COLUMN last_catalog_no INT UNSIGNED NOT NULL DEFAULT 0
        COMMENT '해당 부위에서 마지막으로 발급한 번호',
    ADD CONSTRAINT ux__item_type__catalog_code UNIQUE (catalog_code),
    ADD CONSTRAINT ck__item_type__catalog_code
        CHECK (catalog_code REGEXP '^[A-Z]{2}$');

ALTER TABLE item
    ADD COLUMN catalog_no INT UNSIGNED NULL
        COMMENT '부위 내 도감 순번',
    ADD COLUMN is_free TINYINT(1) NULL
        COMMENT '기존 FREE를 포함한 무료 지정 여부',
    ADD CONSTRAINT ux__item__type_catalog_no UNIQUE (item_type_id, catalog_no),
    ADD CONSTRAINT ck__item__catalog_no CHECK (catalog_no > 0),
    ADD CONSTRAINT ck__item__is_free CHECK (is_free IN (0, 1));

CREATE TABLE item_translation (
    item_id BIGINT UNSIGNED NOT NULL COMMENT '아이템 ID',
    language_id SMALLINT UNSIGNED NOT NULL COMMENT '기존 언어 ID',
    display_name VARCHAR(128) NOT NULL COMMENT '사용자에게 표시할 이름',
    description TEXT NULL COMMENT '선택 설명',
    PRIMARY KEY (item_id, language_id),
    CONSTRAINT fk__item_translation__item
        FOREIGN KEY (item_id) REFERENCES item (id),
    CONSTRAINT fk__item_translation__language
        FOREIGN KEY (language_id) REFERENCES language (id),
    CONSTRAINT ck__item_translation__display_name
        CHECK (CHAR_LENGTH(TRIM(display_name)) > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='언어별 아이템 이름과 설명';
