CREATE TABLE user_invitation (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    link_id BIGINT UNSIGNED NULL,
    inviter_id BIGINT UNSIGNED NULL,
    invitee_id BIGINT UNSIGNED NULL,
    token_hash CHAR(43) CHARACTER SET ascii COLLATE ascii_bin NULL,
    status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_datetime DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expired_datetime DATETIME NULL,
    PRIMARY KEY (id),
    CONSTRAINT ux__user_invitation__token UNIQUE (token_hash),
    CONSTRAINT ux__user_invitation__recipient UNIQUE (link_id, invitee_id),
    INDEX ix__user_invitation__inviter (inviter_id),
    INDEX ix__user_invitation__pending (invitee_id, status, created_datetime),
    CONSTRAINT fk__user_invitation__link FOREIGN KEY (link_id) REFERENCES user_invitation (id),
    CONSTRAINT fk__user_invitation__inviter FOREIGN KEY (inviter_id) REFERENCES user (id),
    CONSTRAINT fk__user_invitation__invitee FOREIGN KEY (invitee_id) REFERENCES user (id),
    CONSTRAINT ck__user_invitation__status CHECK (
        (link_id IS NULL AND inviter_id IS NOT NULL AND invitee_id IS NULL
         AND token_hash IS NOT NULL AND status IN ('ACTIVE', 'DISABLED'))
        OR
        (link_id IS NOT NULL AND inviter_id IS NULL AND invitee_id IS NOT NULL
         AND token_hash IS NULL AND expired_datetime IS NULL
         AND status IN ('PENDING', 'ACCEPTED', 'DISMISSED'))
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='친구 초대 링크와 수신자별 처리 상태';
