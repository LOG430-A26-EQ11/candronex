
-- Table Outbox : conserve les événements à envoyer à Kafka.
CREATE TABLE outbox_event (
                              event_id UUID NOT NULL,
                              commande_id UUID NOT NULL,
                              event_type VARCHAR(100) NOT NULL,
                              payload TEXT NOT NULL,
                              created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
                              published_at TIMESTAMP NULL,

                              CONSTRAINT pk_outbox_event PRIMARY KEY (event_id),
                              CONSTRAINT fk_outbox_commande
                                  FOREIGN KEY (commande_id) REFERENCES commande(id)
);

-- Aide le Publisher à trouver les événements non publiés.
CREATE INDEX idx_outbox_pending
    ON outbox_event (published_at, created_at);
