# CanDroneX — Phase 2 (microservices)

Trois microservices Spring Boot (Java 21), chacun avec sa base PostgreSQL, derrière une passerelle KrakenD.
Les jetons sont émis par Keycloak (OAuth2 client credentials).

| Conteneur | Rôle | Cas d'utilisation | Exposé sur l'hôte |
|---|---|---|---|
| `api-gateway` (KrakenD) | Point d'entrée unique, vérifie le jeton | — | `GATEWAY_PORT` (8088 dans `.env.example`) |
| `keycloak` | Émet les jetons (realm `candronex`) | — | 8081 |
| `drone-service` + `drone-db` | Gestion des drones | UC-02 | non |
| `commande-service` + `commande-db` | Catalogue et commandes | UC-04 | non |
| `slice-service` + `slice-db` | Activation et inventaire des services | UC-06 | non |
| `swagger-ui` | Contrats OpenAPI | — | 8090 |

Réseaux : `public` relie la passerelle, Keycloak et les 3 services ; chaque service a un réseau privé
avec sa base (`donnees-drone`, `donnees-commande`, `donnees-slice`), qu'aucun autre conteneur ne peut joindre.

## Démarrer

```bash
cp .env.example .env      # puis renseigner les secrets ; ne jamais versionner .env
docker compose up -d --build
```

Réinitialiser les bases : `docker compose down -v`.

Le réseau 5G est simulé par le `MockOpen5GSAdapter` de slice-service. Ses paramètres se règlent dans `.env` :
`MOCK_LATENCE_MIN_MS` / `MOCK_LATENCE_MAX_MS` (300 à 1500 ms par défaut), `MOCK_TAUX_ECHEC` (0.0 par défaut)
et `MOCK_DELAI_ATTENTE_MS` (5000 ms).

## Obtenir un jeton

Clients B2B de démonstration : `inspectra-demo` et `aerotech-demo` (secrets dans `.env`).

```bash
TOKEN=$(curl -s http://localhost:8081/realms/candronex/protocol/openid-connect/token \
  -d grant_type=client_credentials -d client_id=inspectra-demo \
  --data-urlencode "client_secret=$INSPECTRA_DEMO_SECRET" | jq -r .access_token)
```

## Routes publiques (par la passerelle)

| Méthode | Route | |
|---|---|---|
| POST | `/api/drone-service/v1/drone` | UC-02 : enregistrer un drone |
| GET | `/api/drone-service/v1/drone/{droneId}` | UC-02 : consulter un drone |
| POST | `/api/commande-service/v1/commande` | UC-04 : commander (en-tête `Idempotency-Key` obligatoire) |
| GET | `/api/commande-service/v1/commande/{commandeId}` | UC-04 : consulter une commande et l'état de ses éléments |
| GET | `/api/slice-service/v1/service/{serviceId}` | UC-06 : consulter l'état d'un service |

Les routes entre services (identité réseau, activation, services d'une commande) ne sont pas exposées
par la passerelle. Les erreurs suivent le format Problem Details (RFC 9457).

## Scénario de démonstration

```bash
GW=http://localhost:8088   # port choisi dans GATEWAY_PORT

curl -i -X POST $GW/api/drone-service/v1/drone \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"droneId":"DRONE-600","imsi":"999700000000001","iccid":"8999970000000000101","typeSim":"ESIM"}'

curl -i -X POST $GW/api/commande-service/v1/commande \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -H 'Idempotency-Key: demo-600' \
  -d '{"elements":[{"droneId":"DRONE-600","typeService":"C2"},{"droneId":"DRONE-600","typeService":"IMAGERIE"}]}'

# Quelques secondes plus tard : commande COMPLETEE, les deux éléments ACTIF
curl -s $GW/api/commande-service/v1/commande/<commandeId> -H "Authorization: Bearer $TOKEN"
```

Les journaux des 3 services portent le `correlationId` et le `commandeId` : `docker compose logs -f`.

## Contrats OpenAPI

Swagger UI : http://localhost:8090. Les contrats sont dans `openapi/` : `api-gateway.yaml` (API publique,
écrit à la main) et un fichier par service, régénéré à partir du code à chaque `mvn test`.

## Tests

```bash
mvn test        # H2 en mémoire, aucune base ni Keycloak requis
```

Test de charge et P95 du délai d'activation : voir [k6/README.md](k6/README.md).

## Structure

```
pom.xml                    POM parent (Maven multi-modules)
drone-service/  commande-service/  slice-service/
  src/main/java/.../<service>/
    domain/                agrégats, objets valeur, règles, ports (Java pur)
    application/           services applicatifs
    adapter/in/web/        contrôleurs REST, DTO, contrat OpenAPI
    adapter/out/...        persistance JPA, appels REST vers les autres services, mock 5G
  src/main/java/.../commun/   copié dans chaque service (pas de librairie partagée)
  (commande-service contient aussi le module catalogue/)
krakend/krakend.json       routes publiques de la passerelle
keycloak/                  realm importé au démarrage
openapi/                   contrats OpenAPI
k6/                        test de charge et requête SQL du P95
```

## Saga de configuration de flotte

En mode Kafka, UC-17 retourne 202 et une URL de consultation. Les routes POST
`/api/commande-service/v1/commande/{commandeId}/reprise` et
`/api/commande-service/v1/commande/{commandeId}/annulation` exigent
`Idempotency-Key`. Le corps peut contenir `elementIds`. Une liste vide ou
absente sélectionne la commande entière. Un motif est obligatoire pour
l'annulation. Le suivi de flotte accepte le paramètre `configuration`
pour filtrer le détail en conservant les compteurs de la flotte entière.

Kafka livre au moins une fois. Les consommateurs dédupliquent par identité
d'événement ou d'élément, et les projections rejettent les révisions anciennes.
Les schémas et le document AsyncAPI se trouvent dans `contracts/saga`.
Commande publie `FleetConfigurationAccepted` une fois par ordre de flotte,
puis `FleetConfigurationProgressed` pour les résultats intermédiaires.
`processedElements / totalElements` compte les éléments dans un état terminal.
La clôture indique le résultat final. Ces notifications utilisent l'identifiant
de commande comme clé Kafka. La version agrégée additionne les révisions des
éléments en partant de zéro pour chaque élément sans résultat. L'événement
d'acceptation a la révision 0 et une causalité
nulle. Les événements d'activation par élément continuent d'alimenter Slice et
la projection UC-19.

### Migrations Flyway

Le chemin par défaut `classpath:db/migration` convient aux bases neuves et
aux bases migrées depuis la version REST de `main`. Les volumes créés sous
`7509ca5` ont des numéros Flyway déjà occupés par d'autres scripts. Pour
chaque base de cette provenance, configurer la variable Compose correspondante
avec `classpath:db/migration-saga-7509ca5` dans le fichier d'environnement local.

- `CANDRONEX_COMMANDE_FLYWAY_LOCATIONS`
- `CANDRONEX_SLICE_FLYWAY_LOCATIONS`
- `CANDRONEX_FLOTTE_FLYWAY_LOCATIONS`

On peut identifier la provenance en lisant `flyway_schema_history`.
La base Commande de la Saga a `V3__outbox.sql`, la base Slice a
`V2__activation_outbox.sql` et la base Flotte a `V3__projection_kafka.sql`.
Le chemin historique conserve leurs scripts et ajoute les colonnes de `main`
aux versions libres. Conserver le chemin choisi pour chaque base.

### Vue des processus (Arc42 §6)

```mermaid
sequenceDiagram
    participant B2B
    participant Commande
    participant Kafka
    participant Slice
    participant Open5GS
    participant Flotte
    B2B->>Commande: UC-17, clé d’idempotence
    Commande-->>B2B: 202 après commit commande + Outbox
    Commande->>Kafka: CommandeAcceptee
    Kafka->>Slice: Activation par élément
    Kafka->>Flotte: Création de la projection
    Slice->>Open5GS: Provisionnement
    Open5GS-->>Slice: Résultat réseau
    Slice->>Kafka: Résultat via Outbox
    Kafka->>Commande: État élément et fin de flotte
    Kafka->>Flotte: Révision de configuration
    Note over Open5GS,Flotte: UC-18, démarrage individuel séparé
    Open5GS->>Kafka: Confirmation PDU via la sonde
    Kafka->>Flotte: État de la session réseau
    B2B->>Flotte: UC-19, progression et disponibilité
```

UC-10 ne cible que les échecs observés et revérifie le réseau. UC-15 enregistre
une annulation durable. Si la configuration a déjà été confirmée, Slice retire
le profil sauf si une autre association en dépend ou si le réseau refuse le
retrait. Après interruption, Slice distingue une configuration présente,
absente ou indéterminée. Les écritures métier et Outbox sont transactionnelles.
Les doublons après livraison sont filtrés par les Inbox et les révisions.

Pour activer le suivi PDU, démarrer le profil Compose `events` avec
`CANDRONEX_PDU_ENABLED=true`. Fleet lit le topic de la sonde sur son courtier
séparé. La sonde publie un identifiant et un début de session pour chaque DNN.
La jointure s’effectue avec l’empreinte du profil configuré, obtenue de Slice,
dans le suivi déjà isolé par client. Les anciens résultats sans empreinte
restent consultables avec une connectivité inconnue. Les dates d’observation
et de projection de la connectivité sont exposées séparément.
