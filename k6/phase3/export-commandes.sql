-- PostgreSQL, base commande. Lecture seule. psql -v ordre_id=UUID -f ...
-- Schéma main 4a13407 : submitted_at et accepted_at disponibles.
-- Source du roster attendu : inclut les éléments jamais reçus par slice-service.
SET TIME ZONE 'UTC';
COPY (
  SELECT c.id AS ordre_id, c.client_id, c.flotte_id, c.submitted_at, c.accepted_at,
         e.id AS element_id, e.drone_id, e.type_service
  FROM commande c JOIN element_commande e ON e.commande_id = c.id
  WHERE c.id = :'ordre_id'::uuid
  ORDER BY e.drone_id, e.type_service
) TO STDOUT WITH (FORMAT CSV, HEADER TRUE);
