-- UC-17 : heure de fin du traitement d'un élément, quelle que soit l'issue (ACTIF, ECHEC, ECHEC_INDETERMINE).
-- activated_at (configuredAt de l'énoncé) reste réservé aux réussites ; completedAt d'un ordre = dernière completed_at.
ALTER TABLE service ADD COLUMN completed_at TIMESTAMP WITH TIME ZONE;

-- Les échecs antérieurs n'ont jamais eu d'heure : ils restent sans valeur plutôt qu'avec une heure inventée.
UPDATE service SET completed_at = activated_at WHERE etat = 'ACTIF';
