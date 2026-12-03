CREATE TABLE outbox_activation (
                                   id UUID PRIMARY KEY,
                                   service_id UUID NOT NULL REFERENCES service(id),
                                   event_type VARCHAR(80) NOT NULL,
                                   payload JSONB NOT NULL,
                                   kafka_key VARCHAR(128) NOT NULL,
                                   created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
                                   published_at TIMESTAMP WITH TIME ZONE,
                                   attempts INTEGER NOT NULL DEFAULT 0
);

CREATE INDEX ix_outbox_activation_pending
    ON outbox_activation (created_at)
    WHERE published_at IS NULL;