-- Lecture seule. Fenêtre accepted_at couvrant TOUS les ordres du roster,
-- y compris ceux acceptés après la fin de l'émission HTTP.
-- Exporter seulement après point stable / observation finale documentée.
SET TIME ZONE 'UTC';
COPY (
 SELECT commande_id AS ordre_id, client_id, element_id, drone_id, type_service,
        etat, accepted_at, activated_at AS configured_at, completed_at
 FROM service
 WHERE client_id='inspectra-demo'
   AND accepted_at >= :'accepted_from'::timestamptz
   AND accepted_at <= :'accepted_to'::timestamptz
) TO STDOUT WITH (FORMAT CSV, HEADER TRUE);
