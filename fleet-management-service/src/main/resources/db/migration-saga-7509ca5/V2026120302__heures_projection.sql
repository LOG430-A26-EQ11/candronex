ALTER TABLE suivi_ordre_flotte ADD COLUMN accepted_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE suivi_service_drone ADD COLUMN configured_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE suivi_service_drone ADD COLUMN completed_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE suivi_evenement_activation ADD COLUMN configured_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE suivi_evenement_activation ADD COLUMN completed_at TIMESTAMP WITH TIME ZONE;
