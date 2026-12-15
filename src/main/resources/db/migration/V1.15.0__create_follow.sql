ALTER TABLE user
    ADD COLUMN friend_code CHAR(10) CHARACTER SET ascii COLLATE ascii_bin NULL
        COMMENT '친구 검색용 고유 코드',
    ADD CONSTRAINT ux__user__friend_code UNIQUE (friend_code),
    ADD CONSTRAINT ck__user__friend_code
        CHECK (friend_code IS NULL OR friend_code REGEXP '^[a-z0-9]{10}$');

ALTER TABLE user_configuration
    ADD COLUMN share_distance TINYINT(1) NOT NULL DEFAULT 0
        COMMENT '팔로워에게 주간 거리 합계 공유 여부',
    ADD CONSTRAINT ck__user_configuration__share_distance
        CHECK (share_distance IN (0, 1));

CREATE TABLE user_follow (
    follower_id BIGINT UNSIGNED NOT NULL COMMENT '팔로우한 사용자 ID',
    following_id BIGINT UNSIGNED NOT NULL COMMENT '팔로우 대상 사용자 ID',
    created_datetime DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '팔로우 일시',
    PRIMARY KEY (follower_id, following_id),
    INDEX ix__user_follow__following (following_id, follower_id),
    CONSTRAINT fk__user_follow__follower FOREIGN KEY (follower_id) REFERENCES user (id),
    CONSTRAINT fk__user_follow__following FOREIGN KEY (following_id) REFERENCES user (id),
    CONSTRAINT ck__user_follow__distinct_users CHECK (follower_id <> following_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='사용자 간 단방향 팔로우';
