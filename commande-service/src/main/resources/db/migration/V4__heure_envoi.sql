-- UC-17 : submittedAt de l'énoncé, heure d'envoi de l'ordre selon le client (facultative, pour la mesure).
ALTER TABLE commande ADD COLUMN submitted_at TIMESTAMP WITH TIME ZONE;
