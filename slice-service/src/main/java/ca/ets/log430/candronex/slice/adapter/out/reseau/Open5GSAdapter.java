package ca.ets.log430.candronex.slice.adapter.out.reseau;

import ca.ets.log430.candronex.slice.domain.ConfigurationSlice;
import ca.ets.log430.candronex.slice.domain.IdentiteReseau;
import ca.ets.log430.candronex.slice.domain.EtatConfigurationReseau;
import ca.ets.log430.candronex.slice.domain.NetworkProvisioningPort;
import ca.ets.log430.candronex.slice.domain.ResultatProvisionnement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;

import java.net.ConnectException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Adaptateur de sortie RÉEL du NetworkProvisioningPort (Phase 3) : applique la configuration au cœur
 * Open5GS fourni, en passant par l'API REST du simulateur CanDroneX (qui écrit l'abonné dans Open5GS).
 * Passer par le simulateur plutôt que par la WebUI garde son registre de drones à jour : sans lui,
 * le démarrage d'un drone (UC-18) serait refusé.
 *
 * Le simulateur ne connaît que les spécifications de son catalogue ; la slice y est retrouvée par
 * son S-NSSAI (sst + sd), puis DNN et QoS sont comparés : le cœur applique les siens, pas ceux de l'appel,
 * donc tout écart est un ÉCHEC explicite plutôt qu'un succès trompeur.
 */
@Component(ReseauConfig.ADAPTATEUR)
@ConditionalOnProperty(name = "candronex.reseau.adaptateur", havingValue = "open5gs")
public class Open5GSAdapter implements NetworkProvisioningPort {
    private static final Logger log = LoggerFactory.getLogger(Open5GSAdapter.class);

    private final RestClient client;
    private volatile List<SpecificationDto> catalogue;   // lu une fois : le catalogue du simulateur change rarement
    // Sérialisation par drone et limite de concurrence : assurées par le décorateur ReseauBorne, qui enveloppe
    // cet adaptateur (le simulateur n'est pas sûr en concurrence pour un même drone).

    /**
     * Le simulateur ouvre sa session Open5GS au premier POST /slice, et plusieurs ouvertures simultanées se gênent
     * (500). Tant que la session n'est pas réputée ouverte, les POST /slice passent donc un par un ; ensuite
     * ils repassent en parallèle. Une erreur 5xx ou un simulateur injoignable (redémarrage probable) la referme.
     */
    private volatile boolean sessionOuverte;
    private final ReentrantLock ouvertureSession = new ReentrantLock();

    /**
     * Chaque appel est borné : sans délai, un Open5GS congestionné bloquerait le thread pour toujours,
     * puis tous les consommateurs (panne en cascade). Le client JDK distingue les deux dépassements :
     * connexion (requête jamais partie : ÉCHEC) et lecture (peut-être appliquée : INDÉTERMINÉ).
     */
    @Autowired
    public Open5GSAdapter(RestClient.Builder builder,
                          @Value("${candronex.open5gs.url}") String url,
                          @Value("${candronex.open5gs.delai-connexion-ms}") long delaiConnexionMs,
                          @Value("${candronex.open5gs.delai-lecture-ms}") long delaiLectureMs) {
        this(builder.requestFactory(delais(delaiConnexionMs, delaiLectureMs)), url);
        log.info("[adapter.out] Open5GSAdapter délais connexion={} ms lecture={} ms", delaiConnexionMs, delaiLectureMs);
    }

    /** Constructeur de test : le builder vient déjà avec son transport (serveur simulé). */
    Open5GSAdapter(RestClient.Builder builder, String url) {
        this.client = builder.baseUrl(url).build();
        log.info("[adapter.out] Open5GSAdapter simulateur={}", url);
    }

    private static JdkClientHttpRequestFactory delais(long connexionMs, long lectureMs) {
        HttpClient http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(connexionMs))
                .build();
        JdkClientHttpRequestFactory transport = new JdkClientHttpRequestFactory(http);
        transport.setReadTimeout(Duration.ofMillis(lectureMs));
        return transport;
    }

    /**
     * Seul POST /slice écrit dans Open5GS : une erreur avant lui (catalogue, enregistrement du drone) est
     * un ÉCHEC certain. Pendant lui, l'issue n'est certaine que si le simulateur a répondu par un refus (4xx)
     * ou n'a jamais été joint ; sinon (5xx, connexion coupée, délai dépassé) la slice a peut-être été écrite.
     */
    @Override
    public ResultatProvisionnement appliquer(IdentiteReseau abonne, ConfigurationSlice configuration) {
        log.info("[adapter.out] NetworkProvisioningPort.appliquer imsi={} snssai={}", abonne, configuration.snssai());
        String specification;
        try {
            Optional<SpecificationDto> trouvee = specificationPour(configuration);
            if (trouvee.isEmpty()) {
                return ResultatProvisionnement.echec("S-NSSAI " + configuration.snssai() + " absent du catalogue Open5GS");
            }
            List<String> ecarts = ecarts(configuration, trouvee.get());
            if (!ecarts.isEmpty()) {
                // Le cœur appliquerait SA QoS, pas la nôtre : refuser plutôt que d'annoncer un faux succès
                log.warn("[adapter.out] Open5GS : configuration incompatible snssai={} : {}", configuration.snssai(), ecarts);
                return ResultatProvisionnement.echec("Configuration incompatible avec le réseau pour "
                        + configuration.snssai() + " : " + String.join(", ", ecarts));
            }
            specification = trouvee.get().name();
            enregistrerDrone(abonne);
        } catch (RestClientException e) {
            if (injoignable(e)) {
                sessionOuverte = false;
            }
            log.warn("[adapter.out] Open5GS : préparation impossible snssai={} : {}", configuration.snssai(), e.getMessage());
            return ResultatProvisionnement.echec("Simulateur Open5GS : " + e.getMessage());
        }
        return creerSliceSessionProtegee(abonne, configuration, specification);
    }

    @Override
    public EtatConfigurationReseau verifier(IdentiteReseau abonne, ConfigurationSlice configuration) {
        try {
            return trouverSlice(abonne, configuration).isPresent()
                    ? EtatConfigurationReseau.APPLIQUEE : EtatConfigurationReseau.ABSENTE;
        } catch (RestClientException | IllegalStateException e) {
            return EtatConfigurationReseau.INDETERMINEE;
        }
    }

    @Override
    public ResultatProvisionnement retirer(IdentiteReseau abonne, ConfigurationSlice configuration) {
        try {
            Optional<String> id = trouverSlice(abonne, configuration);
            if (id.isPresent()) {
                client.delete().uri("/slice/{id}", id.get()).retrieve().toBodilessEntity();
            }
            return ResultatProvisionnement.succes();
        } catch (HttpClientErrorException.NotFound e) {
            return ResultatProvisionnement.succes();
        } catch (HttpClientErrorException.Conflict e) {
            return ResultatProvisionnement.echec("Le simulateur refuse le retrait : v?rifier la session de la slice");
        } catch (RestClientException | IllegalStateException e) {
            return ResultatProvisionnement.indetermine("Retrait Open5GS non confirm? : " + e.getMessage());
        }
    }

    private Optional<String> trouverSlice(IdentiteReseau abonne, ConfigurationSlice configuration) {
        SpecificationDto specification = specificationPour(configuration)
                .orElseThrow(() -> new IllegalStateException("Sp?cification absente du catalogue Open5GS"));
        if (!ecarts(configuration, specification).isEmpty()) {
            throw new IllegalStateException("Sp?cification incompatible avec le catalogue Open5GS");
        }
        List<SliceDto> slices = client.get()
                .uri(builder -> builder.path("/slice").queryParam("drone", abonne.imsi())
                        .queryParam("sliceSpecification", specification.name()).build())
                .retrieve().body(new ParameterizedTypeReference<List<SliceDto>>() {});
        if (slices == null || slices.size() > 1
                || (!slices.isEmpty() && (slices.get(0).id() == null || slices.get(0).id().isBlank()))) {
            throw new IllegalStateException("R?ponse ambigu? lors de la recherche de la slice");
        }
        return slices.stream().map(SliceDto::id).findFirst();
    }

    private record SliceDto(String id) {}

    private ResultatProvisionnement creerSliceSessionProtegee(IdentiteReseau abonne, ConfigurationSlice configuration,
                                                             String specification) {
        if (!sessionOuverte) {
            ouvertureSession.lock();
            try {
                // revérifier : un autre appel a pu ouvrir la session pendant l'attente du verrou
                if (!sessionOuverte) {
                    return creerSlice(abonne, configuration, specification);
                }
            } finally {
                ouvertureSession.unlock();
            }
        }
        return creerSlice(abonne, configuration, specification);   // hors du verrou : en parallèle
    }

    private ResultatProvisionnement creerSlice(IdentiteReseau abonne, ConfigurationSlice configuration, String specification) {
        try {
            client.post()
                    .uri("/slice")
                    .body(Map.of("drone", abonne.imsi(), "sliceSpecification", specification))
                    .retrieve()
                    .toBodilessEntity();
            sessionOuverte = true;
            log.info("[adapter.out] Open5GS : configuration appliquée snssai={}", configuration.snssai());
            return ResultatProvisionnement.succes();
        } catch (HttpClientErrorException.Conflict dejaPresente) {
            // Rejeu (at-least-once, reprise UC-10) : la slice est déjà là, l'état voulu est atteint
            log.info("[adapter.out] Open5GS : slice déjà présente snssai={}", configuration.snssai());
            return ResultatProvisionnement.succes();
        } catch (HttpClientErrorException refus) {
            log.warn("[adapter.out] Open5GS : configuration refusée snssai={} : {}", configuration.snssai(), refus.getStatusCode());
            return ResultatProvisionnement.echec("Refus du simulateur Open5GS (" + refus.getStatusCode().value() + ")");
        } catch (RestClientException e) {
            if (injoignable(e)) {
                sessionOuverte = false;
                log.warn("[adapter.out] Open5GS : simulateur injoignable");
                return ResultatProvisionnement.echec("Simulateur Open5GS injoignable");
            }
            // 5xx : session à rouvrir. Réponse perdue ou trop lente : la laisser ouverte, sinon une simple
            // congestion ferait attendre tous les appels l'un derrière l'autre, un délai complet à chaque fois.
            sessionOuverte = !(e instanceof HttpServerErrorException);
            log.warn("[adapter.out] Open5GS : issue inconnue snssai={} : {}", configuration.snssai(), e.getMessage());
            return ResultatProvisionnement.indetermine("Issue inconnue côté Open5GS : " + e.getMessage());
        }
    }

    /** Connexion refusée ou trop lente à s'établir : la requête n'est jamais partie. */
    private static boolean injoignable(RestClientException e) {
        return e instanceof ResourceAccessException
                && (e.getCause() instanceof ConnectException || e.getCause() instanceof HttpConnectTimeoutException);
    }

    /** Le simulateur exige un drone enregistré avant sa première slice ; 409 = déjà enregistré, c'est l'état voulu. */
    private void enregistrerDrone(IdentiteReseau abonne) {
        try {
            client.post().uri("/drone").body(Map.of("imsi", abonne.imsi())).retrieve().toBodilessEntity();
        } catch (HttpClientErrorException.Conflict dejaEnregistre) {
            // rien à faire
        }
    }

    private Optional<SpecificationDto> specificationPour(ConfigurationSlice configuration) {
        return catalogue().stream()
                .filter(s -> s.sst() == configuration.sst() && s.sd().equalsIgnoreCase(configuration.sd()))
                .findFirst();
    }

    /**
     * Le S-NSSAI retrouve la slice ; le reste (DNN, QoS) est fixé par la configuration du cœur et ne peut
     * pas être imposé par l'appel. On vérifie donc que ce qui sera appliqué est bien ce qui est demandé.
     */
    static List<String> ecarts(ConfigurationSlice demandee, SpecificationDto reseau) {
        List<String> ecarts = new ArrayList<>();
        if (!demandee.dnn().equals(reseau.dnn())) {
            ecarts.add("dnn " + demandee.dnn() + " ≠ " + reseau.dnn());
        }
        if (demandee.fiveQi() != reseau.fiveQi()) {
            ecarts.add("5QI " + demandee.fiveQi() + " ≠ " + reseau.fiveQi());
        }
        if (demandee.arp() != reseau.arpPriority()) {
            ecarts.add("ARP " + demandee.arp() + " ≠ " + reseau.arpPriority());
        }
        if (!memeDebit(demandee.ambrMontant(), reseau.uplink())) {
            ecarts.add("AMBR montant " + demandee.ambrMontant() + " ≠ " + reseau.uplink());
        }
        if (!memeDebit(demandee.ambrDescendant(), reseau.downlink())) {
            ecarts.add("AMBR descendant " + demandee.ambrDescendant() + " ≠ " + reseau.downlink());
        }
        return ecarts;
    }

    /** « 10 Mbps » = « 10mbps » : espaces et casse ignorés. */
    private static boolean memeDebit(String a, String b) {
        return a != null && b != null
                && a.replaceAll("\\s+", "").equalsIgnoreCase(b.replaceAll("\\s+", ""));
    }

    private List<SpecificationDto> catalogue() {
        if (catalogue == null) {
            catalogue = client.get()
                    .uri("/sliceSpecification?limit=100")
                    .retrieve()
                    .body(new ParameterizedTypeReference<List<SpecificationDto>>() {});
        }
        return catalogue;
    }

    /** DTO dédié : les champs utiles pour retrouver la spécification et vérifier DNN et QoS. */
    record SpecificationDto(String name, int sst, String sd, String dnn,
                            int fiveQi, int arpPriority, String uplink, String downlink) {}
}
