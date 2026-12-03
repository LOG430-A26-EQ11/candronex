ALTER TABLE suivi_service_drone ADD COLUMN empreinte_reseau VARCHAR(64);
ALTER TABLE suivi_service_drone ADD COLUMN dnn VARCHAR(100);
ALTER TABLE suivi_evenement_activation ADD COLUMN empreinte_reseau VARCHAR(64);
ALTER TABLE suivi_evenement_activation ADD COLUMN dnn VARCHAR(100);
CREATE INDEX ix_suivi_empreinte ON suivi_service_drone(empreinte_reseau, dnn, configured_at);
CREATE TABLE suivi_session_pdu (
    empreinte_reseau VARCHAR(64) NOT NULL,
    dnn VARCHAR(100) NOT NULL,
    session_id UUID NOT NULL,
    debut TIMESTAMP WITH TIME ZONE NOT NULL,
    observe_le TIMESTAMP WITH TIME ZONE NOT NULL,
    projete_le TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT clock_timestamp(),
    etat VARCHAR(16) NOT NULL CHECK (etat IN ('CONNECTED','DISCONNECTED')),
    version BIGINT NOT NULL,
    PRIMARY KEY (empreinte_reseau, dnn)
);
CREATE TABLE inbox_connectivite (
    event_id UUID PRIMARY KEY
);
