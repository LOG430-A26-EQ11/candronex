-- ordre_id correspond au commandeId de l'API /commande/flotte.
ALTER TABLE suivi_ordre_flotte ADD COLUMN total_elements INTEGER NOT NULL DEFAULT 0;
ALTER TABLE suivi_service_drone ADD COLUMN element_id UUID;
CREATE UNIQUE INDEX ux_suivi_service_element ON suivi_service_drone(ordre_id, element_id)
    WHERE element_id IS NOT NULL;

-- Inbox durable : un résultat Slice peut arriver avant la création de la projection de l'ordre.
CREATE TABLE suivi_evenement_activation (
    event_id UUID PRIMARY KEY,
    commande_id UUID NOT NULL,
    element_id UUID NOT NULL,
    client_id VARCHAR(64) NOT NULL,
    etat_configuration VARCHAR(32) NOT NULL,
    erreur TEXT,
    recu_le TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    applique BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE INDEX ix_suivi_evenement_non_applique
    ON suivi_evenement_activation(recu_le) WHERE applique = FALSE;
