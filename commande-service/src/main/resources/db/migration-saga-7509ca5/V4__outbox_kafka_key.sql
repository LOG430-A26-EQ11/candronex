ALTER TABLE outbox_event
    ADD COLUMN kafka_key VARCHAR(128);