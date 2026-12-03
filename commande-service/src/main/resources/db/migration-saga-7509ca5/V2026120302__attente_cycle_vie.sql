CREATE TABLE attente_cycle_vie (
    event_id UUID PRIMARY KEY,
    commande_id UUID NOT NULL REFERENCES commande(id)
);
CREATE INDEX ix_attente_cycle_vie_commande ON attente_cycle_vie(commande_id);
