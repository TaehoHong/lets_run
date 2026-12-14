ALTER TABLE activity_log
    DROP CONSTRAINT ck__activity_log__event_source,
    DROP INDEX ux__activity_log__user_event,
    DROP COLUMN event_source,
    ADD UNIQUE KEY ux__activity_log__user_event (user_id, event_type, event_key);
