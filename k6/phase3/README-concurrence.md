# Sensibilité à la concurrence réseau N16 / N32 / N64

Ce complément est une sonde isolée UC-17 (une flotte de 100 drones,
200 configurations C2/IMAGERIE), et non le test soutenu à 1000 ops/s.
Il faut exécuter A (REST) et B (Kafka) pour chacune des trois valeurs
afin de distinguer l'effet de N des différences d'architecture.

## Conditions identiques

- Même machine, même version de `main`, bases de test neuves, même
  composition logique de flotte, graine 42.
- Mock nominal 300–1500 ms, 0 % de panne, timeout réseau 5000 ms,
  16 consommateurs Kafka et pool SQL 64 dans les deux variantes.
- Suivi PDU désactivé, échantillonnage des traces 1 %.
- Seule `RESEAU_CONCURRENCE_MAX` change entre les niveaux ; les
  consommateurs restent fixes afin d'isoler l'effet du garde-fou réseau.
- Une cellule par combinaison constitue un diagnostic. Répéter sur des
  bases neuves si une conclusion statistique est attendue.

## Exécution sur Windows

Depuis la racine du dépôt : Python 3, Docker Compose, k6 (0.54.0 de
référence) disponible dans PATH ou sous `target/k6-local`, et un fichier
`.env` de test local configuré comme pour le banc soutenu. Vérifier les
ressources, notamment la RAM libre ; ne pas exécuter en concurrence
avec le test officiel ou avec un autre banc partageant les ports locaux
8088, 8081, 9090 et 16686. Les projets de ce lanceur sont dédiés et
distincts des projets de la campagne soutenue. Aucun `down -v`.

Le lanceur démarre lui-même la pile de test et l'arrête ensuite en
conservant les volumes. Il refuse les sorties ou volumes déjà utilisés.
Confirmer explicitement l'environnement de test puis effectuer les
commandes une par une, en contrôlant les résultats et les ressources :

```powershell
$env:LOCAL_TEST_CONFIRMED='true'
python k6/phase3/run_concurrency_local.py --variant A --network 16
python k6/phase3/run_concurrency_local.py --variant B --network 16
python k6/phase3/run_concurrency_local.py --variant A --network 32
python k6/phase3/run_concurrency_local.py --variant B --network 32
python k6/phase3/run_concurrency_local.py --variant A --network 64
python k6/phase3/run_concurrency_local.py --variant B --network 64
```

Ne pas enchaîner un autre essai en cas de garde-fou déclenché. Le script
enregistre les mesures disponibles, y compris les échecs, et ne force
pas le débit. Après vérification des ressources, `--retry` crée un
second projet et dossier distinct sans masquer le premier essai.
Le garde-fou Windows exige 3 Gio libres avant démarrage, et arrête la
sonde en dessous de 1 Gio ; les seuils de sécurité ne sont pas des SLA.

## Résultats à transmettre

Le dossier `target/concurrency-local/` (ignoré par Git) contient un
sous-dossier par cellule. Fournir le manifeste, le code de sortie, le
journal et le résumé k6, les exports SQL et leur analyse si disponibles,
ainsi que les séries Prometheus et ressources. Conserver les éventuels
arrêts de sécurité ; ne pas transmettre de `.env` ni de jeton.

Pour les preuves de démonstration, une **sonde distincte** B sur 10 drones
avec échantillonnage 100 % peut être exécutée après les mesures :

```powershell
python k6/phase3/run_concurrency_local.py --variant B --network 16 --trace
```

Elle exporte les traces Jaeger disponibles pour Commande, Slice et Fleet
Management. Vérifier la trace UC-17 et les spans réels dans la réponse ;
ne pas considérer une liste vide comme une preuve. Ses temps ne doivent
pas être fusionnés avec ceux de la campagne de sensibilité.
