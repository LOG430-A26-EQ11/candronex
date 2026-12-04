# Lot 05 — charge soutenue UC-17 (rôles 1 et 5)

## Protocole validé

Option C : caractériser progressivement la capacité, puis exécuter le test
officiel (60 s de montée de 0 à 1000 opérations/s, 300 s à 1000 opérations/s).
Flottes de 10 drones, C2 et IMAGERIE (20 éléments demandés par ordre).
Chaque itération envoie une seule requête métier B2B : 60 % consultations,
30 % ordres de flotte, 10 % enregistrements. Aucun renvoi ni polling ajouté
aux opérations mesurées. Les paliers sont des exécutions indépendantes,
avec remise en état identique avant chaque variante.
Paliers validés (option A) : 1 (essai à blanc), 5, 10, 25, 50, 100, 300,
600 opérations/s puis le profil officiel à 1000 opérations/s. Durées
intermédiaires validées (option B) : 30 s de montée et 120 s de maintien
par palier, y compris l'essai à blanc. Le dépassement d'un seuil
officiel n'interrompt pas automatiquement l'essai (option C) ;
arrêt manuel de sécurité si l'environnement est menacé.

Source DAFi : cahier des charges phase 3 (document 108501, §6.5) :
absence d'itérations abandonnées, erreurs < 1 % hors pannes injectées,
file sans croissance continue, ordres/s et éléments provisionnés/s distincts.
Gabarit phase 3 (108499) et grille corrigée (199685) : analyse architecturale
et qualité ; infrastructure et déploiement restent au rôle 4.

## Contrats observés

Base métier de référence : 391ff2d5431568f08518bea45e5d22f572cd3ad6.
Le contrat de la passerelle et le contrôleur REST confirment les routes
GET drone/commande, POST drone, POST commande/flotte et GET flotte.
Le mode REST A retourne 201 à la création d'un ordre ; le mode Kafka B
retourne 202. Les deux modes sont disponibles dans la même version métier.

## Préparer les entrées (hors mesure)

Le rôle 4 fournit les URLs, deux environnements isolés et les données de
fixture. Un seul client B2B par exécution de ce script ; utiliser le même
client logique pour A/B. Le pool JSON est fourni séparément pour chaque
environnement (UUID locaux différents possibles), avec le même ordre logique,
identités réseau, types de consultation et composition :

```json
{
  "flottes": [
    {"id":"00000000-0000-4000-8000-000000000001",
     "drones":["D-0","D-1","D-2","D-3","D-4","D-5","D-6","D-7","D-8","D-9"]}
  ],
  "consultations":[{"type":"drone","id":"D-0"},
    {"type":"suivi","flotteId":"00000000-0000-4000-8000-000000000001",
     "id":"00000000-0000-4000-8000-000000000002"}]
}
```

Exemple de structure uniquement, pas une fixture officielle. Les données
existantes sont contrôlées via GET en setup ; aucune création massive
implicite. Le fichier ne contient pas de secrets. RUN doit réserver cinq
chiffres uniques pour la campagne (identiques dans les deux bases isolées).
Les enregistrements et clés d'idempotence sont alors reproductibles.
Ne pas réutiliser une base contenant déjà ces identités.

### Reproduire le banc local A/B

Les deux variantes doivent être exécutées successivement, sur le même
code, dans des projets Docker distincts, chacun avec ses propres volumes
de test. Le mock persistant est utilisé et PDU coupé. Pour la référence
locale N16, garder 16 consommateurs Kafka, pool SQL 64, graine 42,
latence mock 300–1500 ms, zéro panne, timeout réseau 5000 ms et traces
1 %. Ne pas changer ces réglages entre A et B. Noter CPU/RAM, ressources
du générateur et tout écart ; ne pas recopier le nombre de VU sans sonde.

Exemple PowerShell (racine du dépôt) pour préparer A, après avoir
configuré les secrets de test dans `.env` ignoré par Git :

```powershell
$env:CANDRONEX_ACTIVATION_MODE='REST' # KAFKA pour B
$env:RESEAU_CONCURRENCE_MAX='16'
$env:SLICE_KAFKA_CONCURRENCY='16'
$env:SLICE_DB_POOL_SIZE='64'
$env:CANDRONEX_PDU_ENABLED='false'
$env:MOCK_GRAINE='42'
$env:MOCK_LATENCE_MIN_MS='300'
$env:MOCK_LATENCE_MAX_MS='1500'
$env:MOCK_TAUX_ECHEC='0'
$env:MOCK_DELAI_ATTENTE_MS='5000'
$env:OTEL_ECHANTILLONNAGE='0.01'
docker compose -p candronex-qualite-a -f docker-compose.yml -f k6/compose.banc.yml -f k6/phase3/compose.local-bench.yml up -d --build api-gateway drone-service fleet-management-service commande-service slice-service jaeger prometheus
```

Attendre la disponibilité réelle de tous les services. Pour B, utiliser
`candronex-qualite-b` et `KAFKA` avec les autres paramètres inchangés ;
arrêter A au préalable (sans supprimer les volumes). Ne jamais lancer
ces commandes sur un projet partagé. Les ports publiés sont exclusivement
sur loopback : passerelle 8088, Keycloak 8081, Prometheus 9090.

Le lanceur local Windows (`../phase3/run_soutenu_local.py`) attend k6
0.54.0 sous `target/k6-local/` (un `k6.exe` dans le sous-arbre) et la
preuve de réutilisation A/B de la flotte indépendante. Il faut d'abord
produire cette preuve dans chaque projet, par exemple via la combinaison
et la sonde suivantes, dans une base neuve :

```powershell
# Seulement après vérification du banc, pour chaque variante A puis B.
$env:LOCAL_TEST_CONFIRMED='true'
python k6/phase3/run_combined_local.py --variant A --run 92001 --rate 10 --seconds 120 --vus 10
# Inspecter le code de sortie et la fin des ordres avant de poursuivre.
python k6/phase3/probe_reuse_local.py --variant A
# Répéter ces deux commandes avec --variant B dans le projet B.
```

Préparer ensuite les 100 flottes mesurées + une référence indépendante
dans chaque variante. Les quatre confirmations ci-dessous ne sont à
renseigner qu'après vérification effective des conditions :

```powershell
$env:TEST_ENV='true'; $env:RESET_VERIFIED='true'
$env:MOCK_RESTARTED='true'; $env:SUPERVISION_CONFIRMED='true'
$env:CLIENT_ID='inspectra-demo'; $env:VARIANTE='A'
$env:BASE_URL='http://127.0.0.1:8088'
$env:KEYCLOAK_URL='http://127.0.0.1:8081'
$env:CLIENT_SECRET=(Get-Content .env | Where-Object {$_ -match '^INSPECTRA_DEMO_SECRET='}).Substring('INSPECTRA_DEMO_SECRET='.Length)
python k6/phase3/fixtures_combine.py --run 94000 --sustained-fleets 100 --output target/sustained-pool-A.json --execute
# Même RUN de fixture mais VARIANTE=B et fichier B dans le banc B.
```

Contrôler la référence, la parité, les preuves SQL/logs et la capacité
du générateur. Quand les deux preuves existent et que les projets sont
isolés, lancer la variante active, avec un nombre de VU fixes réellement
dimensionné et approuvé (`$vus`) ; remettre chaque variante dans des
conditions équivalentes avant son essai. Ne pas réutiliser un RUN déjà
mesuré dans la même base.

```powershell
python k6/phase3/run_soutenu_local.py --variant A --run 95000 --rate 1000 --official --vus $vus --pool target/sustained-pool-A.json
python k6/phase3/export_local_soutenu.py --variant A --run 95000
# Pour une interruption technique, conserver les données partielles :
python k6/phase3/audit_partial_soutenu.py target/soutenu-local/95000-A --output target/officiel-A-partiel.json
```

Reproduire avec B dans le projet B et son pool. Le lanceur Windows garde
des seuils de sécurité pour le poste (RAM, disque, conteneurs actifs) ;
une interruption ou un dépassement de seuil k6 n'est pas une réussite.
Pour un autre environnement, utiliser directement k6 et le relais
ci-dessous, avec supervision équivalente. Conserver pour chaque variante
le manifeste des paramètres, les logs, résumé k6 (si produit), séries
brutes et de ressources, exports métier et snapshot horodaté. Ne pas
attendre indéfiniment une vidange massive : signaler les incomplets.

## Exécution après validation

Variables d'environnement requises :

- TEST_ENV, RESET_VERIFIED, MOCK_RESTARTED, SUPERVISION_CONFIRMED :
  confirmations explicites `true` avant toute charge ; ne pas les
  déclarer tant que le rôle 4 et le responsable de l'essai n'ont pas
  vérifié les faits.
- MODE : caracterisation ou officiel (débit et durées verrouillés en officiel).
- DEBIT : requis en caractérisation (palier approuvé). MONTEE_S et PALIER_S
  facultatifs ; doivent correspondre au profil validé (30/120 ou 60/300).
- TIMEOUT_S : facultatif, 10 s (valeur validée pour HTTP k6).
- PRE_VUS, MAX_VUS : valeur à déterminer après sonde ;
  PRE_VUS = MAX_VUS pour la mesure. DIMENSIONNEMENT=true autorise une
  allocation dynamique seulement lors d'une caractérisation non mesurée.
- POLITIQUE_FLOTTES : unique (aucun partage de drones, pool suffisant)
  ou cycle (réutilisation explicite, y compris chevauchement possible).
- REUSE_EVIDENCE_FILE : obligatoire si cycle en mode officiel ; preuve
  déclarative A/B revue (voir docs/phase3-roles1-5/reutilisation-flottes.md).
- RUN, VARIANTE (A ou B), POOL_FILE, SUMMARY_FILE, CLIENT_ID (inspectra-demo),
  BASE_URL, TOKEN_RELAY_URL et TOKEN_RELAY_KEY. Le relais local reçoit
  KEYCLOAK_URL et CLIENT_SECRET (variables d'environnement).
  Les secrets sont injectés, jamais enregistrés.
- SETUP_TIMEOUT : facultatif, temporisation technique du contrôle des fixtures.

Une fois ces variables effectivement positionnées, démarrer le relais
dans un terminal local du générateur (exemple de port, non imposé) :

```powershell
python k6/soutenu/token_shared.py --port 8877
```

Dans le terminal k6, TOKEN_RELAY_URL=http://127.0.0.1:8877 et la même clé
locale aléatoire TOKEN_RELAY_KEY (au moins 32 caractères). k6 doit tourner
sur le même hôte que le relais, pas dans un conteneur isolé du loopback.
Arrêter le relais après l'essai. Puis :

```powershell
node --test k6/soutenu/plan.test.mjs
k6 inspect k6/soutenu/charge-soutenue.js
k6 run --out json=mesures-brutes.json k6/soutenu/charge-soutenue.js
```

Exécuter d'abord chaque palier de caractérisation approuvé, puis le profil
officiel inchangé. Utiliser un fichier brut et un résumé distincts par
variante et répétition ; conserver hors Git. Le jeton OAuth initial est
obtenu via le relais en setup et partagé entre VU. Le relais synchronise
le renouvellement avant expiration (marge technique 30 s) ; il journalise
les émissions Keycloak, sans jeton ni secret. Les appels locaux des VU
sont comptés séparément et leur effet sur le générateur doit être contrôlé.
Le setup est hors mesure. Les opérations
de montée encore en cours peuvent finir pendant le palier : distinguer les
tags scenario et les horodatages bruts. Les opérations au palier sont
comptées à la réponse ; 300000 réponses requises pour le test officiel.

## Mesures et limites

- b2b_operations, b2b_erreurs, b2b_latence_ms (tags scénario et opération)
  : débit, erreurs et latence HTTP ; authenticité du code attendu A/B.
- ordres_acceptes et elements_demandes_acceptes : admission, **pas**
  provisionnement terminé. Diviser les compteurs du palier par 300 s pour
  une estimation par cohorte ; analyser aussi les horodatages réels.
- auth_relais_appels, auth_erreurs, dropped_iterations et journal du relais : coût du générateur et
  validité du test. Les 4xx/5xx sont conservés dans les métriques HTTP brutes.
- Provisionnement réel, P95 métier UC-17 et backlog : collecter en parallèle
  les timestamps submitted/accepted/configured/completed et les états dans
  les deux environnements. Compter les confirmations réseau réussies
  observées dans la fenêtre du palier, pas les admissions multipliées par 20.
  Backlog = éléments acceptés mais pas encore terminés, y compris projection
  et file Kafka en B ; relever une série temporelle et la vidange finale.
  Le SQL existant p95-activation.sql cible les drones K6- : il ne peut
  pas être repris tel quel pour ce pool. Les exports export-commandes-run.sql,
  export-slices-run.sql et analyse_charge.py permettent désormais de calculer
  le backlog métier et les débits observés. Voir le dossier de finalisation.
- Pas de validation de SLA bout en bout à partir des seuls HTTP 201/202.
- Le scénario exige des paramètres explicites mais ne prouve pas que les
  environnements sont équivalents : validation externe avant campagne.

## Checklist / décisions

- [x] Clone lecture seule de main et branche locale phase3-architecture-qualite.
- [x] Contrats A et branche B inspectés, sources DAFi identifiées.
- [x] Plan déterministe 60/30/10, taille 10, scénario paramétrable.
- [x] Tests synthétiques du plan ; aucune mesure réelle.
- [x] Récupérer et intégrer les archives 01–03 fournies ; 32 tests
  synthétiques reproduits avec succès. Plan du mélange partagé avec le lot 03.
- [x] Valider les paliers intermédiaires (option A).
- [x] Valider les durées intermédiaires (option B, 30/120 s).
- [x] Valider la concurrence réseau (option C) : référence 16, essais complémentaires 32 et 64 pour chaque variante, autres conditions inchangées. Aucun réglage Docker appliqué.
- [x] Méthode de détermination CPU/RAM selon capacités réelles (option C).
- [x] Approche hybride de réutilisation validée ; preuve A/B exigée pour cycle officiel.
- [x] Méthode de dimensionnement k6 validée (option C, préallocation en mesure).
- [x] Client unique Inspectra (option A) pour tous les benchmarks,
  y compris la charge combinée. Le scénario et le lanceur isolé refusent un autre client.
- [x] Timeout HTTP k6 validé (option B) : 10 s, distinct du timeout réseau
  5 s et du timeout actuel de la passerelle 5 s.
- [x] Consultations validées (option C) : 30 % GET drone, 30 % GET suivi
  UC-19 ; métriques HTTP distinctes. La fraîcheur du suivi reste à mesurer.
- [x] OAuth validé (option B) : jeton partagé via setup et renouvellement
  synchronisé. Source DAFi 108497, page 11. Relais local testé synthétiquement.
- [x] Arrêt de sécurité validé (option C) : ne pas interrompre sur un simple
  échec de SLA ; arrêt manuel en cas de menace technique ou de perte de
  supervision. Voir docs/phase3-roles1-5/arret-securite.md.
- [ ] Confirmer le budget effectif avec rôle 4 et les débits des essais de sensibilité après la caractérisation de référence,
  tester la réutilisation, déterminer les VU par sonde,
  temporisation du suivi isolé, vérifier le coût réel du relais OAuth et fixtures de consultations.
- [x] Ralentissement progressif validé (option C) : normal 300–1500 ms,
  ×2 600–3000 ms, ×3 900–4500 ms. Comparer A/B sans injection de pannes
  simultanée ; aucune configuration de déploiement modifiée.
- [x] Approche hybride d'observabilité validée (option C) : exigences
  officielles §6.2/6.5 et seuils internes dérivés de caractérisation.
- [x] Graines appariées validées (option C). Le planificateur isolé
  dérive une graine du run réservé, commune à A/B et distincte entre
  répétitions. Nominal 0 % et dégradé 5 %.
- [x] Timeout réseau validé (option A) : 5000 ms pour A/B, y compris
  les profils de ralentissement. Distinct du timeout HTTP du générateur.
- [ ] Vérifier les paramètres effectifs du mock et
  collecte de backlog et métriques métier A/B ; dégager les seuils internes
  à partir des données réelles.
- [ ] Faire le contrôle de parité avec les environnements du rôle 4,
  exécuter caractérisation et test officiel, puis rédiger l'ADR sur preuves.

Ne pas interpréter les valeurs de plan.test.mjs comme une décision
expérimentale. Aucun push, aucun changement métier ou de déploiement.
