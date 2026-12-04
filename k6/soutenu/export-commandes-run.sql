-- Lecture seule. La clé du scénario contient RUN (5 chiffres) puis index.
-- psql -v run_id=12345 -f ...
SET TIME ZONE 'UTC';
COPY (
 SELECT c.id AS ordre_id, c.client_id, c.flotte_id, c.cle_idempotence,
        c.submitted_at, c.accepted_at, e.id AS element_id, e.drone_id, e.type_service
 FROM commande c JOIN element_commande e ON e.commande_id=c.id
 WHERE c.client_id='inspectra-demo'
   AND c.cle_idempotence LIKE '00000000-0000-4000-8000-' || :'run_id' || '%'
 ORDER BY c.id,e.drone_id,e.type_service
) TO STDOUT WITH (FORMAT CSV, HEADER TRUE);
