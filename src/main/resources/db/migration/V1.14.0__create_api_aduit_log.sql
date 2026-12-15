CREATE TABLE api_aduit_log (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    user_id BIGINT UNSIGNED NOT NULL,
    event_type VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    event_source VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    event_key BINARY(16) NOT NULL,
    recorded_datetime DATETIME(6) NOT NULL,
    purge_after_datetime DATETIME(6) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY ux__api_aduit_log__user_event (user_id, event_type, event_source, event_key),
    KEY ix__api_aduit_log__user_id (user_id, id),
    KEY ix__api_aduit_log__purge_after (purge_after_datetime),
    CONSTRAINT ck__api_aduit_log__event_type CHECK (event_type IN (
        'LOGIN', 'LOGOUT', 'RUN_START', 'RUN_SHARE', 'RUN_FINISH',
        'RUN_PAUSE', 'RUN_RESUME', 'ITEM_PURCHASE', 'ITEM_EQUIP'
    )),
    CONSTRAINT ck__api_aduit_log__event_source CHECK (event_source IN ('SERVER', 'APP'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
