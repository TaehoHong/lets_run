CREATE TABLE mcp_connection (
    user_id BIGINT UNSIGNED NOT NULL COMMENT '연결을 승인한 사용자 ID',
    ai_service VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '연결한 AI 서비스(chatgpt, claude)',
    authorization_code_hash CHAR(43) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '연결을 만든 인가 코드의 SHA-256',
    access_token_hash CHAR(43) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '액세스 토큰의 SHA-256',
    access_token_expire_datetime DATETIME(6) NOT NULL COMMENT '액세스 토큰 만료 일시(UTC)',
    refresh_token_hash CHAR(43) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '현재 갱신 토큰의 SHA-256',
    previous_refresh_token_hash CHAR(43) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '직전 갱신 토큰의 SHA-256',
    token_issued_datetime DATETIME(6) NOT NULL COMMENT '마지막 토큰 발급 일시(UTC)',
    connected_datetime DATETIME(6) NOT NULL COMMENT '연결 일시(UTC)',
    last_used_datetime DATETIME(6) NOT NULL COMMENT '마지막 사용 일시(UTC)',
    PRIMARY KEY (user_id, ai_service),
    CONSTRAINT ux__mcp_connection__access_token_hash UNIQUE (access_token_hash),
    CONSTRAINT ux__mcp_connection__refresh_token_hash UNIQUE (refresh_token_hash),
    INDEX ix__mcp_connection__previous_refresh_token_hash (previous_refresh_token_hash),
    INDEX ix__mcp_connection__last_used_datetime (last_used_datetime),
    CONSTRAINT fk__mcp_connection__user FOREIGN KEY (user_id) REFERENCES user (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='회원이 승인한 외부 AI 서비스 연결';
