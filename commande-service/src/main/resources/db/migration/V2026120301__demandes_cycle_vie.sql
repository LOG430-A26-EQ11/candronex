CREATE TABLE demande_cycle_vie (
    id UUID PRIMARY KEY,
    commande_id UUID NOT NULL REFERENCES commande(id),
    cle VARCHAR(100) NOT NULL,
    contenu TEXT NOT NULL,
    nb_elements INTEGER NOT NULL,
    cree_le TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (commande_id, cle)
);

ALTER TABLE element_commande ADD COLUMN revision_resultat BIGINT NOT NULL DEFAULT -1;
ALTER TABLE element_commande ADD COLUMN etat_resultat VARCHAR(32);
CREATE TABLE inbox_resultat_commande (
    event_id UUID PRIMARY KEY,
    recu_le TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE resultat_ordre_flotte (
    commande_id UUID PRIMARY KEY REFERENCES commande(id),
    signature_resultat TEXT NOT NULL
);
