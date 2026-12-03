# CanDroneX — provisioning et activation de slices sur Open5GS

Service Spring Boot qui gère le cycle de vie de drones sur un cœur 5G Open5GS : enregistrement, slices (abonnement), allumage et sessions PDU avec UERANSIM, observation des sessions. Il s'utilise par trois façades équivalentes : un serveur MCP, une API REST et la ligne de commande.

## Démarrage rapide

Prérequis : Docker Desktop (ou OrbStack sur Mac) avec au moins 4 Go de mémoire alloués, et Postman pour la collection REST. Java 21 et Maven ne servent que pour développer hors conteneur.

1. Extraire l'archive et ouvrir un terminal dans le dossier `candronex-simulateur/`.
2. Démarrer tout le logiciel. Le premier lancement compile UERANSIM et le serveur : compter de 5 à 15 minutes.
   ```bash
   docker compose up -d --build
   ```
3. Attendre que le gNB soit prêt : dans `docker compose ps`, le service `gnb` doit être `healthy`.
4. Vérifier le serveur : `curl http://127.0.0.1:8091/drone` renvoie le drone `208930000000101` et ses deux slices.
5. Dans Postman, importer `postman/candronex-api.postman_collection.json` et `postman/candronex-local.postman_environment.json`, choisir l'environnement « CanDroneX local », puis exécuter le dossier « Cycle de vie ».
6. La sonde de sessions démarre avec le reste : `events_list_recent` et `GET /event` fonctionnent tout de suite. Pour publier aussi les événements dans Kafka : `docker compose --profile events up -d --build`.
7. Pour tout arrêter : `docker compose --profile events down`.

Pour un client MCP, `.mcp.json` (Claude Code) et `.cursor/mcp.json` (Cursor) pointent déjà vers <http://127.0.0.1:8090/mcp>.

> Les mots de passe et les clés fournis sont des valeurs de démonstration, publiques : WebUI Open5GS `admin` / `1423`, keystore `config/mcp-localhost.p12` (mot de passe `candronex`), clés K et OPc des UE UERANSIM. Ne les réutilisez nulle part ailleurs.

## Drones et slices

Enregistrer un drone et lui configurer des slices sont deux étapes séparées, dans deux fichiers :

| Fichier | Étape | Contenu |
|---|---|---|
| `config/drones.yaml` | **enregistrement** | l'identité de chaque drone : son IMSI, et au besoin MSISDN, K et OPc. Aucune slice. |
| `config/slices.yaml` | **configuration** | le catalogue des slices, défini une seule fois, puis les slices de chaque drone, choisies dans ce catalogue |

Un drone s'enregistre avec une seule ligne. Sans `k`/`opc`, il prend les valeurs de `defaults` (les clés de l'UE UERANSIM par défaut). Sans `msisdn`, il reçoit `0900` suivi des six derniers chiffres de son IMSI.

```yaml
# config/drones.yaml
defaults:
  k: "8baf473f2f8fd09487cccbd7097c6862"
  opc: "8e27b6af0e692e750f32667a3b14605d"
drones:
  - imsi: "208930000000101"
  - imsi: "208930000000102"
```

```yaml
# config/slices.yaml
catalog:
  - { name: commande-controle, sst: 2, sd: "000001", dnn: dronecmd, five-qi: 80, arp-priority: 1, uplink: "10 Mbps", downlink: "10 Mbps" }
  - { name: imagerie, sst: 1, sd: "000002", dnn: droneimg, five-qi: 9, arp-priority: 8, uplink: "50 Mbps", downlink: "200 Mbps" }
assignments:
  - { imsi: "208930000000101", slices: [commande-controle, imagerie] }
```

Ici, `208930000000102` est enregistré mais n'a encore aucune slice. Il n'existe donc pas dans Open5GS, et les outils d'activation le refusent avec un message clair.

| Slice du catalogue | S-NSSAI | DNN | 5QI | ARP | AMBR session (UL / DL) |
|---|---|---|---|---|---|
| Commande et contrôle (C2) | SST 2 (URLLC), SD `000001` | `dronecmd` | 80 | 1 | 10 / 10 Mbps |
| Imagerie | SST 1 (eMBB), SD `000002` | `droneimg` | 9 | 8 | 50 / 200 Mbps |

L'ordre du catalogue décide de la slice par défaut : un drone qui a les deux slices a C2 par défaut, quel que soit l'ordre dans lequel elles ont été ajoutées.

Par le MCP ou l'API REST, on ne touche pas aux fichiers :

```text
drones_register   imsi=208930000000102                        POST /drone   → enregistré, aucune slice, rien dans Open5GS
slices_add        imsi=208930000000102 slice=commande-controle POST /slice   → abonné créé dans Open5GS avec C2
slices_add        imsi=208930000000102 slice=imagerie          POST /slice   → abonnement réécrit avec C2 + imagerie
```

`slices_add` et `slices_remove` traitent **une slice à la fois** et réécrivent l'abonnement Open5GS à chaque appel. Quand la dernière slice est supprimée, l'abonné disparaît d'Open5GS mais le drone reste enregistré. `drones_unregister` refuse un drone qui a encore des slices, et `slices_remove` une slice dont la session est ouverte.

Dans un vrai cœur 5G, les clés d'authentification et les slices souscrites sont deux jeux de données distincts de l'UDR. Open5GS les range dans un seul document `Subscriber`. C'est pourquoi l'abonné n'y est écrit qu'à la première slice : sans slice, l'AMF refuserait de toute façon le drone.

PLMN `20893` (MCC 208, MNC 93). Les deux fichiers sont relus dès qu'ils changent : un drone ajouté à la main est visible au prochain appel, sans recompiler ni redémarrer. Un fichier invalide laisse la dernière configuration valide en place, et l'erreur est rapportée par l'outil appelé. Les outils réécrivent entièrement les deux fichiers, donc des commentaires ajoutés à la main y sont perdus. L'ancien format, avec des `slices:` dans chaque entrée de `drones.yaml`, est encore lu : il est converti à la première écriture. `CANDRONEX_DRONES_FILE` et `CANDRONEX_SLICES_FILE` donnent d'autres chemins. Par défaut, `slices.yaml` est à côté de `drones.yaml`.

Écrire l'abonnement ne rend pas une slice active. Trois couches sont distinctes :

1. la configuration des fonctions réseau (AMF, NSSF, SMF, UPF) dit quelles slices le réseau offre ;
2. l'abonnement (ce programme) dit que cet IMSI a le droit de les utiliser ;
3. une session PDU avec une adresse IP signifie que le drone est actif.

Le programme ne modifie pas les YAML des fonctions réseau. Les deux slices sont déjà déclarées dans `docker/open5gs/config/` et dans `docker/ueransim/gnb.yaml`. Une nouvelle slice au catalogue (nouveau DNN ou nouveau S-NSSAI) demande de modifier ces fichiers, puis de redémarrer les services concernés (`docker compose up -d --force-recreate amf nssf smf upf gnb`).

## Lancer

Prérequis : Docker (Docker Desktop ou OrbStack sur Mac). Java 21 et Maven ne servent que pour développer.

Tout le logiciel tient dans **un seul** `docker-compose.yaml`, à la racine. Son projet s'appelle `drone-simulator` : c'est le groupe qui apparaît dans Docker Desktop.

```bash
docker compose up -d --build                     # cœur 5G + gNB + serveur CanDroneX + sonde de sessions
docker compose --profile events up -d --build    # + Kafka
docker compose ps                                 # gnb doit être « healthy » : NG Setup réussi avec l'AMF
```

| Groupe | Services | Sur le Mac |
|---|---|---|
| Cœur 5G Open5GS | `mongodb`, `nrf`, `ausf`, `udm`, `udr`, `pcf`, `nssf`, `bsf`, `amf`, `smf`, `upf`, `webui` | WebUI <http://localhost:9999> (`admin` / `1423`) |
| Radio | `gnb` : le gNB UERANSIM partagé | — |
| CanDroneX | `server` : MCP et REST | MCP <http://127.0.0.1:8090/mcp>, REST <http://127.0.0.1:8091> |
| Événements | `session-probe` ; `kafka` avec le profil `events` | sonde <http://localhost:8095/events>, Kafka `localhost:9092` |

Le premier `--build` construit trois images : `candronex-server:local` (le serveur, compilé par Maven dans le conteneur), `candronex-ueransim:local` (UERANSIM compilé depuis ses sources, plusieurs minutes) et `candronex-session-probe:local`. Si `candronex-ueransim.tar` est fourni (image `linux/arm64`, pour les Mac Apple Silicon seulement), `docker load -i candronex-ueransim.tar` évite la compilation d'UERANSIM : lancer alors `docker compose up -d` sans `--build`, et seules les images manquantes sont construites.

**L'ordre de démarrage est géré par le compose.** Mongo a un *healthcheck* : l'UDR et le PCF l'attendent, ce qui évite l'ancien échec du PCF au démarrage à froid. Le gNB attend l'AMF : son script (`docker/ueransim/run-gnb.sh`) relance `nr-gnb` tant que le NG Setup n'a pas réussi. Le serveur démarre après la WebUI et le gNB. S'il doit allumer un drone pendant que le gNB se rattache encore, il attend son NG Setup.

**Les drones ne sont pas des services du compose.** Le gNB, unique, est l'infrastructure radio. Chaque drone allumé reçoit son propre conteneur UE, `candronex-ueransim-` suivi des quatre derniers chiffres de l'IMSI, créé par le serveur via le socket Docker et marqué `candronex.role=drone`. Un seul conteneur ne peut pas porter deux UE : les interfaces `uesimtun` se chevaucheraient. Les adresses des sessions tombent dans `10.45.0.0/16` (`dronecmd`) et `10.46.0.0/16` (`droneimg`).

**À l'arrêt**, `docker compose down` arrête d'abord le serveur, qui éteint proprement ses drones (désenregistrement, puis suppression de leurs conteneurs), puis le reste. Pour garder les drones allumés après l'arrêt du serveur : `UERANSIM_RELEASE_ON_SHUTDOWN=false`. Pour supprimer à la main des drones restés allumés :

```bash
docker ps --filter label=candronex.role=drone                          # les drones allumés
docker rm -f $(docker ps -aq --filter label=candronex.role=drone)      # tous les supprimer
```

Les adresses fixes du réseau `open5gs` (`10.33.33.0/24`) sont sous `.128` : le cœur de `.2` à `.22`, le gNB en `.30`. Docker attribue les autres, dont le serveur et les drones, à partir de `.128`. Seuls les ports listés plus haut sont publiés sur le Mac : le SCTP 38412 de l'AMF reste sur le réseau Docker.

**Développer sans conteneur pour le serveur** : arrêter le service `server` (`docker compose stop server`), puis le lancer depuis Maven. Le cœur et le gNB restent dans le compose.

```bash
UERANSIM_NETWORK=open5gs mvn -q -DskipTests spring-boot:run -Dspring-boot.run.profiles=api,mcp
```

### En ligne de commande

Sans profil, le programme exécute **une** opération, affiche son JSON et s'arrête. `CANDRONEX_ACTION` prend le nom de l'outil MCP correspondant ; `CANDRONEX_IMSI`, `CANDRONEX_SLICE` (nom ou DNN) et `CANDRONEX_STATE` (`active` ou `inactive`) en sont les paramètres. Le code de sortie est `0` si l'opération réussit, `2` si elle est refusée.

```bash
run() { UERANSIM_NETWORK=open5gs mvn -q -DskipTests spring-boot:run; }
CANDRONEX_ACTION=drones_register      CANDRONEX_IMSI=208930000000102                           run
CANDRONEX_ACTION=slices_add           CANDRONEX_IMSI=208930000000102 CANDRONEX_SLICE=commande-controle run
CANDRONEX_ACTION=ueransim_start_drone CANDRONEX_IMSI=208930000000102                           run
CANDRONEX_ACTION=slices_list_active   CANDRONEX_IMSI=208930000000102                           run
```

Sans `CANDRONEX_ACTION`, c'est `drones_list`. Les anciennes actions (`provision`, `activate`, `deactivate`…) n'existent plus : elles passaient à côté du service.

## Un service, trois façades : MCP, REST et ligne de commande

Toutes les opérations passent par un seul service, `application/DroneOperations`. Il porte les règles : préconditions, refus, et le JSON renvoyé. Le serveur MCP, l'API REST et la ligne de commande n'en sont que trois façades minces : **mêmes opérations, mêmes refus, même JSON** (en MCP, avec `response_format=json`).

```
  ENTRÉE                            CŒUR                     SORTIE
  mcp/CanDroneXTools        ─┐                        ┌─► DroneRepository ─► adapter/config/YamlDroneRepository  (drones.yaml, slices.yaml)
  api/*ApiController        ─┼─►  DroneOperations   ──┼─► NetworkPort     ─► adapter/open5gs/Open5GsAdapter       (WebUI Open5GS)
  cli/CommandLineFacade     ─┘                        ├─► RadioPort       ─► adapter/ueransim/UeransimActivator   (Docker, UERANSIM)
                                                      └─► EventPort       ─► adapter/probe/SessionProbeAdapter    (sonde du SMF)
```

Le service ne connaît que les quatre ports. Remplacer les fichiers YAML par une base de données, la sonde par une NEF, ou Open5GS par free5GC revient à écrire un autre adaptateur, sans toucher au service ni aux façades.

```bash
mvn -q -DskipTests spring-boot:run -Dspring-boot.run.profiles=mcp       # MCP sur http://127.0.0.1:8090/mcp
mvn -q -DskipTests spring-boot:run -Dspring-boot.run.profiles=api       # REST sur http://127.0.0.1:8091
```

Les deux profils tiennent ensemble dans un seul processus (`api,mcp`), comme dans `docker/server`.

| # | Outil MCP | REST | Réponse |
|---|---|---|---|
| 1 | `drones_register` | `POST /drone` `{"imsi":"…"}` | `201`, `409` si déjà enregistré |
| 2 | `slices_add` | `POST /slice` `{"drone":"…","sliceSpecification":"imagerie"}` | `201`, `409` si déjà créée, `400` hors catalogue |
| 3 | `ueransim_start_drone` | `PATCH /drone/{imsi}` `{"power":"on"}` | `202`, `409` sans slice |
| 4 | `slices_list_active` | `GET /slice?state=active` (`&drone=…`, `&sliceSpecification=…`) | `200` |
| 5 | `events_list_recent` | `GET /event?drone=…&limit=…` | `200`, `503` sans sonde |
| 6 | `ueransim_replace_sessions` | `PATCH /slice/{id}` `{"state":"active"\|"inactive"}` | `200` ouverte, `202` fermeture demandée, `409` drone éteint |
| 7 | `ueransim_release_drone` | `PATCH /drone/{imsi}` `{"power":"off"}` | `202` |
| 8 | `slices_remove` | `DELETE /slice/{id}` | `204`, `409` si sa session est ouverte |
| 9 | `drones_unregister` | `DELETE /drone/{imsi}` | `204`, `409` s'il reste des slices |
| — | `drones_list`, `drones_get` | `GET /drone`, `GET /drone/{imsi}` | `200`, `404` |
| — | `slices_get` | `GET /slice/{id}` | `200`, `404` |
| — | `slices_list_catalog` | `GET /sliceSpecification` | `200` |

Côté MCP, une écriture exige `confirm=true`, et une slice se désigne par `slice_id` ou par `imsi` + `slice` (nom ou DNN). `slices_list_active` prend `state=active` par défaut, ou `inactive`, ou `all`.

Côté REST, le style est celui des Open APIs du TM Forum : collections au singulier, `POST` pour créer, `PATCH` en `application/merge-patch+json` (un seul changement par requête) pour modifier, `DELETE` pour supprimer, aucun `PUT`. Les collections renvoient un tableau, avec les en-têtes `X-Total-Count` et `X-Result-Count` (`offset`, `limit`). Chaque ressource porte `id`, `href` et `@type`. L'`id` d'une slice est dérivé du drone et de la spécification, donc stable sans rien stocker. Les erreurs ont toujours le corps `{"error": "…"}`. Un `PATCH` sans `Content-Type: application/merge-patch+json` répond `415`.

`state` vaut `active` quand la session PDU de la slice est ouverte, avec une adresse. `power` n'est donné que pour un drone seul (`drones_get`, `GET /drone/{imsi}`), puisqu'il faut interroger le simulateur pour le lire.

La collection `postman/candronex-api.postman_collection.json` couvre les neuf étapes dans l'ordre (dossier *Cycle de vie*), la lecture, et les refus attendus. Le cycle utilise un drone neuf (`droneImsi`, par défaut `208930000000150`) et le défait à la fin, donc il peut être rejoué. En ligne de commande :

```bash
npx newman run postman/candronex-api.postman_collection.json
```

## Allumer un drone et observer son activation

Dans un vrai réseau, ce n'est pas l'OSS qui active une slice : il autorise (l'abonnement), puis le drone ouvre lui-même ses sessions et le réseau le constate. Deux pièces reproduisent ce découpage.

**Allumer un drone** (`ueransim_start_drone`, `PATCH /drone/{imsi}` `{"power":"on"}`) démarre l'UE d'un seul drone sur le gNB partagé, sans toucher aux autres drones et sans recréer le gNB (il est démarré seulement s'il manque). Le service vérifie que le drone a des slices et un abonnement, puis rend la main : le drone s'enregistre et ouvre ses sessions seul. Un drone déjà allumé n'est pas redémarré.

**Éteindre un drone** (`ueransim_release_drone`, `{"power":"off"}`) envoie `deregister switch-off` à l'UE avant d'arrêter son conteneur. Sans ce désenregistrement, le réseau garderait ses sessions ouvertes.

**Ouvrir ou fermer une seule session** (`ueransim_replace_sessions`, `PATCH /slice/{id}`) passe par `nr-cli ps-establish` ou `ps-release` dans l'UE déjà attaché : les autres sessions du drone restent ouvertes.

**La sonde de sessions** (`docker/events/session-probe`) lit le journal du SMF d'Open5GS. C'est donc le réseau qui annonce qu'un drone est actif, pas le simulateur. Elle publie quatre événements :

| Événement | Quand |
|---|---|
| `PDU_SES_EST` | le SMF a ouvert une session et attribué l'adresse du drone |
| `PDU_SES_REL` | le SMF a fermé une session |
| `DRONE_ACTIVATED` | première session ouverte pour ce drone |
| `DRONE_DEACTIVATED` | dernière session fermée pour ce drone |

Chaque événement porte le SUPI, le DNN, le S-NSSAI (lu dans `docker/open5gs/config/smf.yaml`), l'adresse et l'heure. Les noms suivent `Nsmf_EventExposure` (3GPP TS 29.508). La sonde est donc un adaptateur qu'une vraie NEF pourrait remplacer.

```json
{"eventId": "0d035f7c-…", "event": "PDU_SES_EST", "timeStamp": "2026-10-28T17:47:50.507Z",
 "supi": "imsi-208930000000101", "source": "ogs-smf", "dnn": "dronecmd",
 "snssai": {"sst": 2, "sd": "000001"}, "ueIpv4Addr": "10.45.0.2"}
```

La sonde démarre avec le reste du compose. Kafka est optionnel : il démarre avec le profil `events`.

```bash
docker compose up -d --build                     # la sonde, sans Kafka
docker compose --profile events up -d --build    # la sonde et Kafka
```

Les événements arrivent :

- sur **`GET http://localhost:8095/events`** (`?supi=imsi-…&limit=20`), toujours, repris par `events_list_recent` et `GET /event`. `GET /sessions` donne les sessions ouvertes connues de la sonde ;
- dans **Kafka**, s'il tourne, topic `pdu-session-events`, avec le SUPI comme clé : les événements d'un même drone restent ordonnés. Depuis le Mac, `localhost:9092` ; sur le réseau Docker, `kafka:19092`. Sans Kafka, la sonde le signale une fois dans son journal et réessaie toutes les 30 s : Kafka démarré plus tard est pris en compte sans redémarrer la sonde ;
- sur un **webhook** optionnel (`WEBHOOK_URL` dans le compose), désactivé par défaut.

Scénario de bout en bout (événements dans l'ordre où ils se produisent ; `events_list_recent` les rend du plus récent au plus ancien) :

```text
slices_add                    imsi=208930000000101 slice=…   → abonnement (autorisation)
ueransim_start_drone          imsi=208930000000101           → le drone s'allume, rend la main
events_list_recent            imsi=208930000000101           → PDU_SES_EST dronecmd, DRONE_ACTIVATED, PDU_SES_EST droneimg
ueransim_release_drone        imsi=208930000000101           → PDU_SES_REL ×2, DRONE_DEACTIVATED
```

Lire le topic directement :

```bash
docker exec candronex-kafka /opt/kafka/bin/kafka-console-consumer.sh \
  --bootstrap-server kafka:19092 --topic pdu-session-events --from-beginning --property print.key=true
```

Limites à connaître :

- La sonde ne lit que les nouvelles lignes du journal. Les sessions ouvertes avant son démarrage lui sont inconnues (`REPLAY_SECONDS` permet de relire les dernières secondes).
- `PDU_SES_EST` correspond au moment où le SMF attribue l'adresse, un peu avant que la session soit utilisable côté drone.
- Les lignes suivies sont celles d'Open5GS v2.7.x (`npcf-handler.c` et `context.c`). Une autre version peut les formuler autrement : les tests `docker/events/session-probe/test_probe.py` en donnent des exemples.
- Un consommateur doit être idempotent : après une reconnexion au journal, un `PDU_SES_REL` peut être publié deux fois.

## Variables

| Variable | Défaut | Rôle |
|---|---|---|
| `CANDRONEX_ACTION` | `drones_list` | ligne de commande : nom de l'outil MCP à exécuter |
| `CANDRONEX_IMSI` | vide | ligne de commande : drone visé |
| `CANDRONEX_SLICE` | vide | ligne de commande : spécification de slice, nom (`imagerie`) ou DNN (`droneimg`) |
| `CANDRONEX_STATE` | vide | ligne de commande : `active` ou `inactive` |
| `OPEN5GS_URL` | `http://localhost:9999` | WebUI Open5GS |
| `UERANSIM_NETWORK` | vide | réseau Docker du cœur ; `open5gs` pour le compose de ce dépôt |
| `UERANSIM_RELEASE_ON_SHUTDOWN` | `true` | serveur : éteindre ses drones à l'arrêt |
| `CANDRONEX_SLICES_FILE` | `slices.yaml` à côté de `drones.yaml` | catalogue des slices et slices de chaque drone |
| `CANDRONEX_PROBE_URL` | `http://localhost:8095` | sonde de sessions lue par `events_list_recent` |

## Structure

```
domain/                 SliceDefinition, DroneSubscriber, SliceSession
port/                   DroneRepository, NetworkPort, RadioPort, EventPort
application/            DroneOperations (le service), SliceConfiguration, Views, OperationException
mcp/                    CanDroneXTools : façade MCP
api/                    DroneApiController, SliceApiController, CatalogEventApiController : façade REST
cli/                    CommandLineFacade : façade ligne de commande
adapter/config/         YamlDroneRepository : config/drones.yaml et config/slices.yaml
adapter/open5gs/        Open5GsAdapter : WebUI v2.7.6, session puis /api/db/Subscriber/{imsi}
adapter/ueransim/       UeransimActivator : un gNB partagé, un conteneur UE par drone
adapter/probe/          SessionProbeAdapter : la sonde de sessions
docker-compose.yaml     tout le logiciel : cœur, gNB, serveur, sonde, et le profil events (Kafka)
docker/open5gs/config/  YAML des fonctions réseau (PLMN 208/93, les deux DNN)
docker/ueransim/        Dockerfile de l'image candronex-ueransim:local, gnb.yaml, run-gnb.sh
docker/server/          Dockerfile du serveur
docker/events/          la sonde de sessions (journal du SMF → événements)
postman/                candronex-api : le cycle de vie, la lecture et les refus attendus
mcp/evaluations/        questions d'évaluation du serveur MCP
```

Open5GS range l'abonnement dans un seul document `Subscriber` : identité, clés, AMBR, et une entrée par slice (S-NSSAI, DNN, 5QI, ARP, débit de session).

## Notes

- **5QI de la slice C2** : la QoS par défaut d'une session PDU doit être non-GBR, d'où le 5QI 80 (non-GBR, 10 ms). Un 5QI GBR à délai critique (ex. 82) relèverait d'un flux QoS dédié, non provisionné ici.
- Il n'y a pas d'API de gestion de slices 3GPP (NSMF, TS 28.531/28.541) dans Open5GS : ce programme travaille au niveau des données d'abonnement. La traduction d'une commande TMF en profil de slice reste le rôle de la façade CanDroneX.
- Le client vise la WebUI `borieher/webui:v2.7.6` (`/api/db/Subscriber`, identifiant = IMSI).
- `docker compose up --build` construit les images pour l'architecture de la machine (Intel ou Apple Silicon). Seul `candronex-ueransim.tar`, quand il est fourni, est limité à `linux/arm64`.
