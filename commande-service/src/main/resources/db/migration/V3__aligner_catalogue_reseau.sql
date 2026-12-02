-- Phase 3 : aligner le catalogue sur ce que le cœur Open5GS fourni sait réellement appliquer.
-- Les DNN et profils QoS sont fixés dans la configuration du cœur (SMF, UPF) : le SMF ne connaît que
-- dronecmd et droneimg. Notre catalogue doit vendre ce que le réseau peut livrer ; sinon l'Open5GSAdapter
-- refuse la configuration (écart DNN/QoS = ÉCHEC explicite, jamais un faux succès).
-- C2 : 5QI 80 (10 ms, pertes 1e-6), plus adapté au contrôle d'un drone que l'ancien 5QI 7 (100 ms, 1e-3).
-- Les commandes existantes gardent leurs caractéristiques figées : seul le catalogue change.
UPDATE specification_service
SET dnn = 'dronecmd', five_qi = 80, arp = 1, ambr_montant = '10 Mbps', ambr_descendant = '10 Mbps'
WHERE type_service = 'C2';

UPDATE specification_service
SET dnn = 'droneimg', five_qi = 9, arp = 8, ambr_montant = '50 Mbps', ambr_descendant = '200 Mbps'
WHERE type_service = 'IMAGERIE';
