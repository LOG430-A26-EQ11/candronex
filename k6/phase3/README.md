# CanDroneX — outillage qualité Phase 3 (lot 01)

Statut : outillage testé, avec sondes locales A/B réalisées. Les essais
officiels locaux à 1000 ops/s ont été interrompus par le garde-fou mémoire.
Base métier de référence : `391ff2d5431568f08518bea45e5d22f572cd3ad6`.
Voir [le protocole soutenu](../soutenu/README.md) pour la reproduction.
Outil approuvé : k6. Aucun fichier de phase 2 ou Java métier n'est remplacé.

## 1. Préparation

Utiliser un clone de la version contenant ces scripts et des bases de
test isolées. Vérifier les différences de schéma, routes et métriques si
le code métier de référence a évolué. Ne pas modifier le déploiement
partagé ni les données de développement.

## 2. Sonde de préparation (pas un benchmark officiel)

Le script `fleet-smoke.js` utilise les routes publiques réellement observées dans KrakenD : création drone, création flotte, ajout de drones, création d'ordre de flotte, lecture d'ordre et UC-19. La préparation crée N drones et une flotte de test; elle ne supprime aucune donnée. Exécuter **uniquement** sur des bases de test dédiées. Le script n'effectue pas automatiquement de `docker compose down -v`. La soumission nominale attend 201 pour la référence actuelle A et 202 pour la cible B (à revalider après rebase); un écart est signalé plutôt que masqué. Les sondes de lecture sont des observations et non des horodatages métier.

Exemple POSIX (depuis la racine, avec la pile de test déjà démarrée et `.env` local configuré) :

```bash
mkdir -p k6/resultats/phase3/000001
# Adapter le nom de réseau Docker si COMPOSE_PROJECT_NAME est différent.
# Exemple uniquement : vérifier la variante et l'environnement avant de lancer.
docker run --rm --network candronex_public --env-file .env \
  -e TEST_ENV=true -e VARIANT=A -e RUN_ID=000001 -e FLEET_SIZE=10 \
  -v "$PWD/k6:/scripts:ro" grafana/k6:0.54.0 \
  run /scripts/phase3/fleet-smoke.js > k6/resultats/phase3/000001/sonde.log 2>&1
```

`RUN_ID` doit être unique dans les bases utilisées (six chiffres) ; pour un essai A/B avec données réinitialisées, utiliser la même identité logique. `CLIENT_ID`, `CLIENT_SECRET`, `BASE_URL` et `KEYCLOAK_URL` peuvent être fournis par variables. Ne pas versionner de secrets. `POLL_TIMEOUT_S` et `POLL_INTERVAL_S` sont des paramètres de diagnostic, pas des paramètres approuvés du protocole comparatif. Les entrées `P3_RECORD` du journal contiennent la soumission, l'identifiant d'ordre, les observations et l'état UC-19. Elles ne contiennent pas le JWT. Le script ne compte pas les appels de préparation comme débit soutenu.

## 3. Exports métier en lecture seule

À effectuer sur des données de test dans un état stable après l'essai, sur le même ordre. Remplacer les variables par l'identifiant renvoyé par la sonde; vérifier les noms d'utilisateurs et de bases dans le compose actuel. Les scripts SQL doivent être relus après chaque évolution de schéma.

```bash
ORDER_ID='UUID_DE_L_ORDRE'
OUT=k6/resultats/phase3/000001
# -q supprime les messages SET; -X ignore les fichiers psql locaux; ON_ERROR_STOP signale une erreur.
docker compose exec -T commande-db psql -X -q -v ON_ERROR_STOP=1 \
  -U commande -d commande -v ordre_id="$ORDER_ID" \
  < k6/phase3/export-commandes.sql > "$OUT/commandes.csv"
docker compose exec -T slice-db psql -X -q -v ON_ERROR_STOP=1 \
  -U slice -d slice -v ordre_id="$ORDER_ID" \
  < k6/phase3/export-slices.sql > "$OUT/slices.csv"
python3 k6/phase3/analyze.py --commandes "$OUT/commandes.csv" \
  --slices "$OUT/slices.csv" --taille 10 --output "$OUT/analyse.json"
# Ajouter --submitted-at HORODATAGE_ISO_AVEC_FUSEAU extrait du journal pour le délai client -> métier.
```

Le calculateur part du roster de la base commande, puis rapproche les éléments effectivement présents dans slice-service par `element_id`. Ainsi, un élément jamais reçu n'est pas exclu du dénominateur. Le délai d'un drone complet est max(C2, Imagerie) - acceptedAt. Un drone incomplet est classé au-delà de 5 s et représenté par `incomplet` quand un percentile l'inclut. Méthode nearest-rank, analogue à percentile_disc; à valider avant campagne officielle. Les migrations actuelles ajoutent `submitted_at` et `completed_at` : le calculateur exploite ces données, sans assimiler fin terminale et configuration réussie. Aucun résultat partiel n'est transformé en succès complet. Les exports ne sont pas des transactions distribuées; ils ne doivent être faits qu'à un point stable ou avec une méthode de snapshot validée.

## 4. Tests locaux du calculateur

```bash
cd k6/phase3
python3 -m unittest -v
node --input-type=module --check < fleet-smoke.js
```

La vérification Node est syntaxique uniquement, ne résout pas les modules k6 et ne valide pas le comportement de la passerelle. Les tests Python vérifient des fixtures et, pour un audit, les résultats historiques du dépôt ; ce ne sont pas des mesures nouvelles.

## 5. À ne pas confondre avec la campagne officielle

Le banc A/B, les graines, les horodatages et les scénarios sont préparés ;
voir charge-combinee.js et ../soutenu/charge-soutenue.js. Le profil combiné,
les environnements A/B, la collecte Prometheus et les essais réels restent
à valider. La sonde isolée ne démontre pas les seuils 5 s/500 ms/60 s.
Les scripts historiques `k6/charge.js`, `k6/p95-activation.sql` et leurs résultats restent intacts.
