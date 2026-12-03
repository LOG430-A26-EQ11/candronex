ALTER TABLE commande ADD COLUMN flotte_id UUID;
ALTER TABLE commande ADD COLUMN accepted_at TIMESTAMP WITH TIME ZONE;

UPDATE commande c
SET accepted_at = c.cree_le AT TIME ZONE 'UTC',
    flotte_id = (
        SELECT (o.payload::jsonb ->> 'flotteId')::uuid
        FROM outbox_event o
        WHERE o.commande_id = c.id AND o.event_type = 'CommandeAcceptee'
        ORDER BY o.created_at, o.event_id
        LIMIT 1
    );
