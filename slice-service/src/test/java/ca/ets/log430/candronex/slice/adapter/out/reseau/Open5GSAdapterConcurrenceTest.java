package ca.ets.log430.candronex.slice.adapter.out.reseau;

import ca.ets.log430.candronex.slice.domain.ConfigurationSlice;
import ca.ets.log430.candronex.slice.domain.IdentiteReseau;
import ca.ets.log430.candronex.slice.domain.ResultatProvisionnement;
import ca.ets.log430.candronex.slice.domain.ResultatProvisionnement.Issue;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Le simulateur n'est pas sûr en concurrence pour un même drone (constaté sur le système réel : deux POST /drone
 * simultanés donnent un 400 au perdant). Le garde-fou ReseauBorne doit donc sérialiser les appels d'un même IMSI,
 * sans pour autant sérialiser les drones différents. Le faux simulateur est multithread et lent (200 ms),
 * et il mesure le nombre de requêtes simultanées, par IMSI et au total.
 */
class Open5GSAdapterConcurrenceTest {

    private static final ConfigurationSlice C2 = new ConfigurationSlice(2, "000001", "dronecmd", 80, 1, "10 Mbps", "10 Mbps");
    private static final ConfigurationSlice IMAGERIE = new ConfigurationSlice(1, "000002", "droneimg", 9, 8, "50 Mbps", "200 Mbps");
    private static final String CATALOGUE = """
            [{"name": "commande-controle", "sst": 2, "sd": "000001", "dnn": "dronecmd", "fiveQi": 80, "arpPriority": 1, "uplink": "10 Mbps", "downlink": "10 Mbps"},
             {"name": "imagerie", "sst": 1, "sd": "000002", "dnn": "droneimg", "fiveQi": 9, "arpPriority": 8, "uplink": "50 Mbps", "downlink": "200 Mbps"}]""";
    private static final Pattern IMSI = Pattern.compile("\"(?:imsi|drone)\"\\s*:\\s*\"(\\d+)\"");
    private static final long LATENCE_MS = 200;

    private final Map<String, AtomicInteger> enCoursParImsi = new ConcurrentHashMap<>();
    private final AtomicInteger maxMemeImsi = new AtomicInteger();
    private final AtomicInteger enCoursTotal = new AtomicInteger();
    private final AtomicInteger maxTotal = new AtomicInteger();

    private HttpServer simulateur;
    private ReseauBorne reseau;

    @BeforeEach
    void demarrer() throws IOException {
        simulateur = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        simulateur.setExecutor(Executors.newCachedThreadPool());   // multithread, comme le vrai simulateur
        simulateur.createContext("/sliceSpecification", ex -> repondre(ex, 200, CATALOGUE));
        simulateur.createContext("/drone", this::lent);
        simulateur.createContext("/slice", this::lent);
        simulateur.start();
        String url = "http://127.0.0.1:" + simulateur.getAddress().getPort();
        // Comme en production : l'adaptateur enveloppé par le garde-fou (verrou par IMSI + limite globale)
        reseau = new ReseauBorne(new Open5GSAdapter(RestClient.builder(), url, 1000, 5000), 16);
    }

    @AfterEach
    void arreter() {
        simulateur.stop(0);
    }

    @Test
    void lesDeuxSlicesDUnMemeDroneNeSontJamaisEnvoyeesEnMemeTemps() throws Exception {
        IdentiteReseau drone = new IdentiteReseau("208930000000301");

        List<ResultatProvisionnement> resultats = enParallele(
                () -> reseau.appliquer(drone, C2),
                () -> reseau.appliquer(drone, IMAGERIE));

        assertThat(resultats).extracting(ResultatProvisionnement::issue).containsOnly(Issue.SUCCES);
        assertThat(maxMemeImsi.get()).isEqualTo(1);
    }

    @Test
    void desDronesDifferentsRestentProvisionnesEnParallele() throws Exception {
        List<ResultatProvisionnement> resultats = enParallele(
                () -> reseau.appliquer(new IdentiteReseau("208930000000302"), C2),
                () -> reseau.appliquer(new IdentiteReseau("208930000000303"), C2));

        assertThat(resultats).extracting(ResultatProvisionnement::issue).containsOnly(Issue.SUCCES);
        assertThat(maxTotal.get()).isGreaterThanOrEqualTo(2);
    }

    @SafeVarargs
    private static List<ResultatProvisionnement> enParallele(
            java.util.concurrent.Callable<ResultatProvisionnement>... appels) throws Exception {
        try (var executeur = Executors.newVirtualThreadPerTaskExecutor()) {   // comme slice-service
            List<Future<ResultatProvisionnement>> futurs = executeur.invokeAll(List.of(appels));
            return futurs.stream().map(f -> {
                try {
                    return f.get();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }).toList();
        }
    }

    /** Requête lente qui compte les requêtes simultanées pour le même IMSI et au total. */
    private void lent(HttpExchange echange) throws IOException {
        String corps = new String(echange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        Matcher m = IMSI.matcher(corps);
        String imsi = m.find() ? m.group(1) : "?";
        AtomicInteger memeImsi = enCoursParImsi.computeIfAbsent(imsi, k -> new AtomicInteger());
        maxMemeImsi.accumulateAndGet(memeImsi.incrementAndGet(), Math::max);
        maxTotal.accumulateAndGet(enCoursTotal.incrementAndGet(), Math::max);
        try {
            Thread.sleep(LATENCE_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            memeImsi.decrementAndGet();
            enCoursTotal.decrementAndGet();
        }
        repondre(echange, 201, "{}");
    }

    private static void repondre(HttpExchange echange, int statut, String json) throws IOException {
        byte[] corps = json.getBytes(StandardCharsets.UTF_8);
        echange.getResponseHeaders().set("Content-Type", "application/json");
        echange.sendResponseHeaders(statut, corps.length);
        echange.getResponseBody().write(corps);
        echange.close();
    }
}
