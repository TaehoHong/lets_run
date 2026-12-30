-- 구매 경로가 없는 아이템은 기본 지급·이벤트 등으로만 획득한다.
ALTER TABLE item
    ADD COLUMN purchase_method VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NULL AFTER point,
    ADD COLUMN paid_currency_price INT UNSIGNED NULL AFTER purchase_method,
    ADD CONSTRAINT ck__item__purchase_method CHECK (
        purchase_method IS NULL OR purchase_method IN ('POINT', 'POINT_OR_PAID_CURRENCY', 'PAID_CURRENCY', 'CASH')
    ),
    ADD CONSTRAINT ck__item__paid_currency_price CHECK (
        paid_currency_price IS NULL OR
        (purchase_method IS NOT NULL AND purchase_method IN ('POINT_OR_PAID_CURRENCY', 'PAID_CURRENCY')
         AND paid_currency_price BETWEEN 1 AND 2147483647)
    );

UPDATE item SET purchase_method = 'POINT' WHERE point > 0 AND is_free = 0;

CREATE TABLE product (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    product_code VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name VARCHAR(128) NOT NULL,
    paid_currency_amount INT UNSIGNED NULL COMMENT '반복 구매 가능한 충전 상품의 지급량',
    is_enabled TINYINT(1) NOT NULL DEFAULT 0,
    start_datetime DATETIME(3) NULL,
    end_datetime DATETIME(3) NULL,
    created_datetime DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_datetime DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    CONSTRAINT ux__product__product_code UNIQUE (product_code),
    CONSTRAINT ck__product__paid_currency_amount CHECK (paid_currency_amount BETWEEN 1 AND 2147483647),
    CONSTRAINT ck__product__period CHECK (start_datetime < end_datetime)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='판매 상품';

-- 차액 결제는 별도 거래로 기록한다. 광고 제거 권한은 단품과 일반 팩에만 있다.
INSERT INTO product (product_code, name, paid_currency_amount, is_enabled)
VALUES ('STAR_30', '별 30개', 30, 1),
       ('STAR_120', '별 120개', 120, 1),
       ('STAR_270', '별 270개', 270, 1),
       ('STAR_810', '별 810개', 810, 1),
       ('BACKGROUND_HAN_NIGHT', '한강 야경', NULL, 1),
       ('AD_REMOVAL', '광고 제거', NULL, 1),
       ('SUPPORTER_PACK', '태호군 서포터 팩', NULL, 1),
       ('SUPPORTER_PACK_UPGRADE', '태호군 서포터 팩 업그레이드', NULL, 1);

CREATE TABLE product_item (
    product_id BIGINT UNSIGNED NOT NULL,
    item_id BIGINT UNSIGNED NOT NULL,
    PRIMARY KEY (product_id, item_id),
    INDEX ix__product_item__item (item_id),
    CONSTRAINT fk__product_item__product FOREIGN KEY (product_id) REFERENCES product (id),
    CONSTRAINT fk__product_item__item FOREIGN KEY (item_id) REFERENCES item (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='상품에 포함된 아이템';

-- 기존 의상 86종의 도감 번호를 유지한다. 신발 분리 스크립트 실행 전에도 SH1~16은 예약한다.
INSERT INTO item_type (id, name, catalog_code, last_catalog_no)
SELECT 4, 'SHOE', 'SH', 16 WHERE NOT EXISTS (SELECT 1 FROM item_type WHERE id = 4);
INSERT INTO item_type (id, name, catalog_code, last_catalog_no) VALUES (5, 'BACKGROUND', 'BG', 8);

INSERT INTO item (item_type_id, catalog_no, name, file_path, unity_file_path, point, paid_currency_price, purchase_method, is_free)
VALUES (5, 1, 'golden-han', 'assets/character/scene/', '', 0, 30, 'PAID_CURRENCY', 0),
       (5, 2, 'morning-track', 'assets/character/scene/', '', 500, NULL, 'POINT', 0),
       (5, 3, 'snow-hills', 'assets/character/scene/', '', 1000, NULL, 'POINT', 0),
       (5, 4, 'spring-bank', 'assets/character/scene/', '', 0, 30, 'PAID_CURRENCY', 0),
       (5, 5, 'berry-mail', 'assets/character/scene/', '', 0, 30, 'PAID_CURRENCY', 0),
       (5, 6, 'hero-city', 'assets/character/scene/', '', 1000, 30, 'POINT_OR_PAID_CURRENCY', 0),
       (5, 7, 'han-night', 'assets/character/scene/', '', 0, NULL, 'CASH', 0),
       (5, 8, 'moon-ripples', 'assets/character/scene/', '', 0, 30, 'PAID_CURRENCY', 0),
       (1, 38, 'strawberry-hair', 'items/Hair/', '', 0, 30, 'PAID_CURRENCY', 0),
       (1, 39, 'mooncat-hair', 'items/Hair/', '', 0, 30, 'PAID_CURRENCY', 0),
       (2, 19, 'strawberry-top', 'items/Cloth/', '', 0, 30, 'PAID_CURRENCY', 0),
       (2, 20, 'mooncat-top', 'items/Cloth/', '', 0, 30, 'PAID_CURRENCY', 0),
       (3, 17, 'strawberry-bottom', 'items/Pant/', '', 0, 30, 'PAID_CURRENCY', 0),
       (3, 18, 'mooncat-bottom', 'items/Pant/', '', 1000, 30, 'POINT_OR_PAID_CURRENCY', 0),
       (4, 17, 'strawberry-shoes', 'items/Shoe/', '', 1000, 30, 'POINT_OR_PAID_CURRENCY', 0),
       (4, 18, 'mooncat-shoes', 'items/Shoe/', '', 0, 30, 'PAID_CURRENCY', 0),
       (2, 21, 'golden-top', 'items/Cloth/', '', 0, NULL, 'CASH', 0),
       (3, 19, 'golden-bottom', 'items/Pant/', '', 0, NULL, 'CASH', 0),
       (4, 19, 'golden-shoes', 'items/Shoe/', '', 0, NULL, 'CASH', 0);

UPDATE item_type t JOIN (SELECT item_type_id, MAX(catalog_no) AS last_no FROM item GROUP BY item_type_id) i
ON i.item_type_id = t.id SET t.last_catalog_no = GREATEST(t.last_catalog_no, i.last_no);

INSERT INTO item_translation (item_id, language_id, display_name)
SELECT i.id, l.id, IF(l.code = 'ko', names.ko, names.ja)
FROM (
    SELECT 'golden-han' AS resource_key, '황금빛 한강' AS ko, '黄金の漢江' AS ja
    UNION ALL SELECT 'morning-track', '아침 운동장', '朝の運動場'
    UNION ALL SELECT 'snow-hills', '눈 덮인 언덕', '雪の丘'
    UNION ALL SELECT 'spring-bank', '벚꽃 산책로', '桜の散歩道'
    UNION ALL SELECT 'berry-mail', '딸기 우편길', 'いちごの配達路'
    UNION ALL SELECT 'hero-city', '히어로 시티', 'ヒーローシティ'
    UNION ALL SELECT 'han-night', '한강 야경', '漢江の夜景'
    UNION ALL SELECT 'moon-ripples', '달빛 물결', '月明かりの波紋'
    UNION ALL SELECT 'strawberry-hair', '딸기 모자 헤어', 'いちご帽子ヘア'
    UNION ALL SELECT 'strawberry-top', '우편 가방 상의', '郵便バッグ付きシャツ'
    UNION ALL SELECT 'strawberry-bottom', '우표 무늬 하의', '切手柄のパンツ'
    UNION ALL SELECT 'strawberry-shoes', '딸기 운동화', 'いちごスニーカー'
    UNION ALL SELECT 'mooncat-hair', '고양이 귀 헤어', '猫耳ヘア'
    UNION ALL SELECT 'mooncat-top', '반사광 상의', 'リフレクターシャツ'
    UNION ALL SELECT 'mooncat-bottom', '야간 러닝 팬츠', 'ナイトランパンツ'
    UNION ALL SELECT 'mooncat-shoes', '달빛 러닝화', '月明かりのランニングシューズ'
    UNION ALL SELECT 'golden-top', '황금 새싹 상의', '黄金の若葉シャツ'
    UNION ALL SELECT 'golden-bottom', '황금 새싹 하의', '黄金の若葉パンツ'
    UNION ALL SELECT 'golden-shoes', '황금 새싹 신발', '黄金の若葉シューズ'
) names
JOIN item i ON i.name = names.resource_key
JOIN language l ON l.code IN ('ko', 'ja');

INSERT INTO product_item (product_id, item_id)
SELECT p.id, i.id FROM product p JOIN item i
ON (p.product_code = 'BACKGROUND_HAN_NIGHT' AND i.name = 'han-night')
OR (p.product_code IN ('SUPPORTER_PACK', 'SUPPORTER_PACK_UPGRADE')
    AND i.name IN ('golden-top', 'golden-bottom', 'golden-shoes'));

CREATE TABLE store_platform (
    id TINYINT UNSIGNED NOT NULL,
    code VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name VARCHAR(64) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT ux__store_platform__code UNIQUE (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='결제 스토어 플랫폼';

INSERT INTO store_platform (id, code, name)
VALUES (1, 'APP_STORE', 'Apple App Store'), (2, 'GOOGLE_PLAY', 'Google Play');

CREATE TABLE store_product (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    product_id BIGINT UNSIGNED NOT NULL,
    platform_id TINYINT UNSIGNED NOT NULL,
    app_id VARCHAR(255) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    store_sku VARCHAR(255) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    is_enabled TINYINT(1) NOT NULL DEFAULT 0,
    created_datetime DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_datetime DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    CONSTRAINT ux__store_product__sku UNIQUE (platform_id, app_id, store_sku),
    INDEX ix__store_product__product (product_id),
    CONSTRAINT fk__store_product__platform FOREIGN KEY (platform_id) REFERENCES store_platform (id),
    CONSTRAINT fk__store_product__product FOREIGN KEY (product_id) REFERENCES product (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='플랫폼과 앱별 스토어 상품 매핑';

-- 개발 앱에서만 조회한다. 실제 가격과 통화는 각 스토어의 상품 정보를 사용한다.
INSERT INTO store_product (product_id, platform_id, app_id, store_sku, is_enabled)
SELECT p.id, platform.id, 'com.runtaeho.runtaeho.dev', LOWER(p.product_code), 1
FROM product p CROSS JOIN store_platform platform;

CREATE TABLE billing_account (
    user_id BIGINT UNSIGNED NOT NULL,
    account_uuid CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_datetime DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (user_id),
    CONSTRAINT ux__billing_account__uuid UNIQUE (account_uuid),
    CONSTRAINT fk__billing_account__user FOREIGN KEY (user_id) REFERENCES user (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='스토어 구매와 회원을 연결하는 계정 식별자';

CREATE TABLE billing_purchase (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    user_id BIGINT UNSIGNED NOT NULL,
    platform_id TINYINT UNSIGNED NOT NULL,
    environment VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    app_id VARCHAR(255) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    store_sku VARCHAR(255) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    purchase_key_hash CHAR(43) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '원거래 ID 또는 구매 토큰의 SHA-256',
    purchase_key_encrypted TEXT CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    store_transaction_id VARCHAR(255) CHARACTER SET ascii COLLATE ascii_bin NULL,
    store_order_id VARCHAR(255) CHARACTER SET ascii COLLATE ascii_bin NULL,
    status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    purchase_amount DECIMAL(20,6) NULL,
    paid_currency_amount INT UNSIGNED NULL COMMENT '최초 검증 시 확정한 충전 수량',
    currency_code CHAR(3) CHARACTER SET ascii COLLATE ascii_bin NULL,
    purchased_datetime DATETIME(3) NULL,
    last_verified_datetime DATETIME(3) NOT NULL,
    granted_datetime DATETIME(3) NULL,
    revoked_datetime DATETIME(3) NULL,
    acknowledged_datetime DATETIME(3) NULL,
    next_retry_datetime DATETIME(3) NULL,
    retry_count INT UNSIGNED NOT NULL DEFAULT 0,
    version BIGINT UNSIGNED NOT NULL DEFAULT 0,
    created_datetime DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_datetime DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    CONSTRAINT ux__billing_purchase__key UNIQUE (platform_id, environment, app_id, purchase_key_hash),
    INDEX ix__billing_purchase__user (user_id, status),
    INDEX ix__billing_purchase__product (platform_id, app_id, store_sku),
    INDEX ix__billing_purchase__retry (next_retry_datetime, id),
    CONSTRAINT fk__billing_purchase__account FOREIGN KEY (user_id) REFERENCES billing_account (user_id),
    CONSTRAINT fk__billing_purchase__product FOREIGN KEY (platform_id, app_id, store_sku)
        REFERENCES store_product (platform_id, app_id, store_sku),
    CONSTRAINT ck__billing_purchase__environment CHECK (environment IN ('SANDBOX', 'TEST', 'PRODUCTION')),
    CONSTRAINT ck__billing_purchase__status CHECK (status IN ('PENDING', 'GRANTED', 'CANCELED', 'REVOKED')),
    CONSTRAINT ck__billing_purchase__amount CHECK (
        (purchase_amount IS NULL AND currency_code IS NULL)
        OR (purchase_amount IS NOT NULL AND purchase_amount >= 0 AND currency_code IS NOT NULL)
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='스토어 검증 거래와 현재 지급 상태';

CREATE TABLE billing_purchase_status_history (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    purchase_id BIGINT UNSIGNED NOT NULL,
    status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    change_source VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    reason_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    event_datetime DATETIME(3) NOT NULL,
    created_datetime DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    INDEX ix__billing_purchase_status_history__purchase (purchase_id, id),
    CONSTRAINT fk__billing_purchase_status_history__purchase FOREIGN KEY (purchase_id) REFERENCES billing_purchase (id),
    CONSTRAINT ck__billing_purchase_status_history__status CHECK (status IN ('PENDING', 'GRANTED', 'CANCELED', 'REVOKED')),
    CONSTRAINT ck__billing_purchase_status_history__source CHECK (
        change_source IN ('PURCHASE', 'RESTORE', 'NOTIFICATION', 'RECONCILIATION')
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='구매 상태가 변경될 때마다 기록하는 이력';

CREATE TABLE billing_purchase_grant (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    purchase_id BIGINT UNSIGNED NOT NULL,
    item_id BIGINT UNSIGNED NOT NULL,
    user_item_id BIGINT UNSIGNED NULL COMMENT '결제로 생성한 보유 행, 기존 보유분은 NULL',
    granted_datetime DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    CONSTRAINT ux__billing_purchase_grant__item UNIQUE (purchase_id, item_id),
    INDEX ix__billing_purchase_grant__item (item_id),
    INDEX ix__billing_purchase_grant__user_item (user_item_id),
    CONSTRAINT fk__billing_purchase_grant__purchase FOREIGN KEY (purchase_id) REFERENCES billing_purchase (id),
    CONSTRAINT fk__billing_purchase_grant__item FOREIGN KEY (item_id) REFERENCES item (id),
    CONSTRAINT fk__billing_purchase_grant__user_item FOREIGN KEY (user_item_id) REFERENCES user_item (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='구매 당시 실제 지급한 아바타 아이템과 보유 근거';

-- 회원 행을 잠근 뒤 순서대로 기록한다. 환불 후 음수 잔액을 허용한다.
CREATE TABLE paid_currency_history (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    user_id BIGINT UNSIGNED NOT NULL,
    change_type VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    amount BIGINT NOT NULL COMMENT '부호가 있는 증감량',
    balance BIGINT NOT NULL COMMENT '변동 직후 잔액',
    purchase_id BIGINT UNSIGNED NULL COMMENT '충전 원거래',
    user_item_id BIGINT UNSIGNED NULL COMMENT '구매로 발급한 보유 아이템',
    created_datetime DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    INDEX ix__paid_currency_history__user (user_id, id),
    INDEX ix__paid_currency_history__purchase (purchase_id, id),
    CONSTRAINT ux__paid_currency_history__item UNIQUE (user_item_id),
    CONSTRAINT fk__paid_currency_history__user FOREIGN KEY (user_id) REFERENCES user (id),
    CONSTRAINT fk__paid_currency_history__item FOREIGN KEY (user_item_id) REFERENCES user_item (id),
    CONSTRAINT ck__paid_currency_history__source CHECK (
        (change_type = 'PURCHASE' AND amount < 0 AND user_item_id IS NOT NULL AND purchase_id IS NULL)
        OR (change_type = 'REFUND' AND amount < 0 AND purchase_id IS NOT NULL AND user_item_id IS NULL)
        OR (change_type IN ('CHARGE', 'RESTORE') AND amount > 0 AND purchase_id IS NOT NULL AND user_item_id IS NULL)
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='유료 재화 거래 원장';

CREATE TABLE billing_webhook_inbox (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    purchase_id BIGINT UNSIGNED NULL,
    platform_id TINYINT UNSIGNED NOT NULL,
    event_scope VARCHAR(512) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '앱과 환경 또는 Pub/Sub 토픽',
    external_event_id VARCHAR(255) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    event_type VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    payload_encrypted LONGTEXT CHARACTER SET ascii COLLATE ascii_bin NULL,
    processing_status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'READY',
    retry_count INT UNSIGNED NOT NULL DEFAULT 0,
    next_retry_datetime DATETIME(3) NULL,
    lock_expire_datetime DATETIME(3) NULL,
    last_error_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    event_datetime DATETIME(3) NOT NULL,
    processed_datetime DATETIME(3) NULL,
    created_datetime DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_datetime DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    CONSTRAINT ux__billing_webhook_inbox__event UNIQUE (platform_id, event_scope, external_event_id),
    INDEX ix__billing_webhook_inbox__purchase (purchase_id),
    INDEX ix__billing_webhook_inbox__retry (processing_status, next_retry_datetime),
    INDEX ix__billing_webhook_inbox__lock (processing_status, lock_expire_datetime),
    CONSTRAINT fk__billing_webhook_inbox__platform FOREIGN KEY (platform_id) REFERENCES store_platform (id),
    CONSTRAINT fk__billing_webhook_inbox__purchase FOREIGN KEY (purchase_id) REFERENCES billing_purchase (id),
    CONSTRAINT ck__billing_webhook_inbox__status CHECK (
        processing_status IN ('READY', 'PROCESSING', 'COMPLETED', 'FAILED', 'IGNORED')
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='스토어 서버 알림 수신 및 재처리 내역';
