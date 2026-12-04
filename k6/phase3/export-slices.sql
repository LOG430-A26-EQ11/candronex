-- PostgreSQL, base slice. Lecture seule. psql -v ordre_id=UUID -f ...
-- activated_at est le passage à ACTIF dans main. Sa correspondance exacte
-- avec la confirmation réseau doit être vérifiée après rebase.
SET TIME ZONE 'UTC';
COPY (
  SELECT commande_id AS ordre_id, client_id, element_id, drone_id,
         type_service, etat, accepted_at, activated_at AS configured_at, completed_at
  FROM service WHERE commande_id = :'ordre_id'::uuid
  ORDER BY drone_id, type_service, element_id
) TO STDOUT WITH (FORMAT CSV, HEADER TRUE);
