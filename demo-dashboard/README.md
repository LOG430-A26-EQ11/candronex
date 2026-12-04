# CanDroneX Fleet & Saga Dashboard

Console locale de démonstration LOG430. Le module Spring Boot 3.5.6 sert l’interface HTML, CSS et JavaScript et relaie les requêtes autorisées par KrakenD. Les projections viennent de Fleet Management, les événements du broker Kafka et les états de commande de Commande Service.

## Démarrer

Depuis la racine du dépôt, avec Docker Desktop et Docker Compose v2, préparez le fichier `.env` comme pour la pile existante. Conservez le mode `CANDRONEX_ACTIVATION_MODE=KAFKA` pour le scénario HTTP 202.

```powershell
docker compose --profile demo up -d --build
```

Si les services métier fonctionnent déjà, cette commande démarre seulement la console.

```powershell
docker compose --profile demo up -d --build --no-deps demo-dashboard
```

Ouvrez **http://localhost:8092**. Compose réserve le port 8090 au MCP du simulateur. Le port hôte de la console peut être configuré par `DEMO_DASHBOARD_PORT` dans votre environnement local. Le service est publié sur l’interface de bouclage.

Connectez-vous avec l’identifiant et le secret d’un client B2B Keycloak autorisé, par exemple `inspectra-demo` ou `aerotech-demo`. Spring Boot échange le secret auprès de Keycloak via OAuth2 `client_credentials` et conserve le jeton en session serveur. Reconnectez-vous à l’expiration du jeton. Le formulaire ne conserve pas le secret.

Pour compiler hors Docker avec Java 21 et Maven.

```powershell
mvn -f demo-dashboard/pom.xml package
```

## Défense orale en cinq minutes

1. Connectez-vous et attendez l’indication **Kafka en direct**. Depuis **Dashboard**, préparez dix drones et créez leur flotte. Vous pouvez aussi sélectionner une flotte déjà consultée ou saisir son identifiant dans UC-17.
2. Cochez **C2 / URLLC** et **Imagerie / eMBB**, puis soumettez un ordre. Montrez le **HTTP 202**, l’identifiant et la clé d’idempotence. Une nouvelle tentative HTTP de la même demande réutilise son corps et sa clé. Une réponse **200** correspond à un ordre déjà enregistré. Le mode REST peut retourner **201**.
3. Ouvrez un événement de la chronologie et montrez les métadonnées et le JSON brut. La chronologie indique les étapes observées pour les événements filtrés.
4. Consultez l’avancement et les lignes individuelles d’UC-19. Comparez les états de configuration, de connexion et READY.
5. Pour reprendre des échecs, ouvrez **Commandes**, consultez l’ordre et sélectionnez les éléments concernés ou laissez la liste vide pour déléguer la sélection au service. Pour demander une annulation, utilisez un ordre encore en cours et saisissez un motif. Filtrez la chronologie sur cet ordre et comparez la projection aux événements d’annulation et de compensation réellement produits.

## Fonctions et limites

- **Drones et flottes** — enregistrement unitaire ou par lots de 10, 50 ou 100, composition de flotte, recherche et sélection. Les API B2B consultent ces ressources à partir d’un identifiant et masquent IMSI et ICCID. Le navigateur garde les références déjà consultées, créées ou observées, par identifiant de client Keycloak. Les ordres historiques absents du cache peuvent être ouverts par identifiant. Les lots peuvent réussir partiellement. Chaque drone réussi est conservé dans la liste locale.
- **Configurations** — soumission, consultation, reprise, annulation et projection par drone via les routes existantes. Le suivi demande une page de 25 drones environ toutes les 3,5 secondes quand un écran de suivi est visible. Les API de projection ne donnent pas le nombre de tentatives par service. Le filtre de configuration s’applique aux services retournés par Fleet Management.
- **Kafka** — le groupe dédié `candronex-demo-dashboard-observer-v1` observe `candronex.commande.charge192.parservice.v1` et `candronex.activation.v1` à partir des nouveaux messages, sans commit d’offset ni publication. L’observateur est limité à 2 500 événements, et le navigateur en conserve jusqu’à 1 500. Les événements SSE sont filtrés selon le `clientId` de l’enveloppe et le `azp` d’un jeton vérifié. Le flux se reconnecte et rattrape les messages encore en mémoire. Les événements perdus pendant un arrêt du module ne sont pas rechargés.
- **Connectivité 5G** — les états réseau et READY viennent de Fleet Management. Le topic `pdu-session-events` contient des SUPI sans identité B2B, et le démarrage/arrêt du simulateur utilise un IMSI sans vérification d’appartenance. Ces interfaces ne sont pas exposées au client B2B du dashboard. La console ne lance aucune action réseau directement. Les transitions réelles exigent la configuration Open5GS et la projection PDU existantes.
- **Observabilité** — mesures de session à partir des événements reçus, fenêtres de 60 secondes, échantillon P95 basé sur le dernier service configuré observé pour chaque couple ordre/drone, et horodatages réels du suivi. Les unités et l’échantillon sont indiqués. Le lag global des consommateurs métier n’est pas exposé dans cette session B2B. Grafana, Prometheus et Jaeger restent accessibles par leurs liens locaux. Les résultats k6 font foi pour les mesures de charge.

Les dossiers de déploiement des services et les scripts k6 restent indépendants du profil `demo`.

## Validation locale

- Compilation Maven sous Java 21 et démarrage de l’image Docker sur le port 8092.
- Connexion Keycloak dans Chromium, création d’une flotte de 10 drones, soumission des 20 éléments avec HTTP 202 et rejeu avec la même clé avec HTTP 200 pour le même ordre.
- Projection UC-19 à 100 %, 20 services configurés, détail par drone et lecture du JSON brut des événements Kafka avec leurs métadonnées.
- Avec un deuxième client B2B, retour HTTP 404 pour le drone, la flotte, l’ordre et la projection du premier client. Les événements du premier client étaient absents du flux du deuxième.
- En pile Docker isolée avec l’adaptateur `mock` existant, reprise HTTP 202 après échec et amélioration de la projection. Une annulation individuelle HTTP 202 a produit `ServiceConfigurationRemoved` et un élément `COMPENSATED`.
- Les transitions Open5GS n’ont pas été vérifiées. Les essais nominaux utilisaient également l’adaptateur `mock` et la projection indiquait zéro drone READY.

## Arrêter la console

```powershell
docker compose --profile demo stop demo-dashboard
```
