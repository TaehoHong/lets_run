ALTER TABLE api_aduit_log
    RENAME TO activity_log,
    RENAME INDEX ux__api_aduit_log__user_event TO ux__activity_log__user_event,
    RENAME INDEX ix__api_aduit_log__user_id TO ix__activity_log__user_id,
    RENAME INDEX ix__api_aduit_log__purge_after TO ix__activity_log__purge_after,
    DROP CONSTRAINT ck__api_aduit_log__event_type,
    DROP CONSTRAINT ck__api_aduit_log__event_source,
    ADD CONSTRAINT ck__activity_log__event_type CHECK (event_type IN (
        'LOGIN', 'LOGOUT', 'RUN_START', 'RUN_SHARE', 'RUN_FINISH',
        'RUN_PAUSE', 'RUN_RESUME', 'ITEM_PURCHASE', 'ITEM_EQUIP'
    )),
    ADD CONSTRAINT ck__activity_log__event_source CHECK (event_source IN ('SERVER', 'APP'));
