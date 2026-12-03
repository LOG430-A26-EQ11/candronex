ALTER TABLE suivi_service_drone ADD COLUMN revision_resultat BIGINT NOT NULL DEFAULT -1;
ALTER TABLE suivi_evenement_activation ADD COLUMN revision_resultat BIGINT NOT NULL DEFAULT 0;
