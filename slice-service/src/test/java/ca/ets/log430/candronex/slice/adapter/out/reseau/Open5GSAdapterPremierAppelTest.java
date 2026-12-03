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
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Le simulateur ouvre sa session Open5GS au premier POST /slice, sans protection : plusieurs premiers appels
 * simultanés se gênent et reçoivent un 500 (constaté sur le système réel, 4 échecs sur 10 après un redémarrage).
 * Le faux simulateur reproduit ce défaut : tant que la session est fermée, deux connexions simultanées échouent.
 */
class Open5GSAdapterPremierAppelTest {

    private static final ConfigurationSlice C2 = new ConfigurationSlice(2, "000001", "dronecmd", 80, 1, "10 Mbps", "10 Mbps");
    private static final String CATALOGUE = """
            [{"name": "commande-controle", "sst": 2, "sd": "000001", "dnn": "dronecmd", "fiveQi": 80, "arpPriority": 1, "uplink": "10 Mbps", "downlink": "10 Mbps"}]""";
    private static final int DRONES = 8;
    private static final long LATENCE_MS = 200;

    private final AtomicInteger connexionsEnCours = new AtomicInteger();
    private final AtomicInteger slicesEnCours = new AtomicInteger();
    private final AtomicInteger maxSlices = new AtomicInteger();
    private volatile boolean sessionSimulateur;
    private volatile boolean enPanne;

    private HttpServer simulateur;
    private ReseauBorne reseau;

    @BeforeEach
    void demarrer() throws IOException {
        simulateur = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        simulateur.setExecutor(Executors.newCachedThreadPool());
        simulateur.createContext("/sliceSpecification", ex -> repondre(ex, 200, CATALOGUE));
        simulateur.createContext("/drone", ex -> repondre(ex, 201, "{}"));
        simulateur.createContext("/slice", this::creerSlice);
        simulateur.start();
        String url = "http://127.0.0.1:" + simulateur.getAddress().getPort();
        reseau = new ReseauBorne(new Open5GSAdapter(RestClient.builder(), url, 1000, 5000), 16);
    }

    @AfterEach
    void arreter() {
        simulateur.stop(0);
    }

    @Test
    void lePremierOrdreApresUnDemarrageReussitEntierementPuisLesAppelsPassentEnParallele() throws Exception {
        assertThat(provisionnerLaFlotte()).containsOnly(Issue.SUCCES);

        // seul le premier appel passe seul : la protection ne doit pas brider le débit ensuite
        assertThat(maxSlices.get()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void apresUneErreurDuSimulateurUnAppelRepasseSeulAvantLesAutres() throws Exception {
        assertThat(provisionnerLaFlotte()).containsOnly(Issue.SUCCES);

        enPanne = true;
        assertThat(reseau.appliquer(new IdentiteReseau("208930000000499"), C2).issue()).isEqualTo(Issue.INDETERMINE);
        enPanne = false;
        sessionSimulateur = false;   // le simulateur a redémarré : sa session est à rouvrir

        assertThat(provisionnerLaFlotte()).containsOnly(Issue.SUCCES);
    }

    private List<Issue> provisionnerLaFlotte() throws Exception {
        List<Callable<ResultatProvisionnement>> appels = IntStream.range(0, DRONES)
                .<Callable<ResultatProvisionnement>>mapToObj(i ->
                        () -> reseau.appliquer(new IdentiteReseau("20893000000040" + i), C2))
                .toList();
        try (var executeur = Executors.newVirtualThreadPerTaskExecutor()) {
            return executeur.invokeAll(appels).stream().map(Future::resultNow)
                    .map(ResultatProvisionnement::issue).toList();
        }
    }

    private void creerSlice(HttpExchange echange) throws IOException {
        echange.getRequestBody().readAllBytes();
        if (enPanne) {
            repondre(echange, 500, "{}");
            return;
        }
        maxSlices.accumulateAndGet(slicesEnCours.incrementAndGet(), Math::max);
        boolean refuse = false;
        try {
            if (!sessionSimulateur) {
                refuse = connexionsEnCours.incrementAndGet() > 1;
                Thread.sleep(LATENCE_MS);
                connexionsEnCours.decrementAndGet();
                sessionSimulateur |= !refuse;
            } else {
                Thread.sleep(LATENCE_MS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            slicesEnCours.decrementAndGet();
        }
        repondre(echange, refuse ? 500 : 201, "{}");
    }

    private static void repondre(HttpExchange echange, int statut, String json) throws IOException {
        byte[] corps = json.getBytes(StandardCharsets.UTF_8);
        echange.getResponseHeaders().set("Content-Type", "application/json");
        echange.sendResponseHeaders(statut, corps.length);
        echange.getResponseBody().write(corps);
        echange.close();
    }
}
