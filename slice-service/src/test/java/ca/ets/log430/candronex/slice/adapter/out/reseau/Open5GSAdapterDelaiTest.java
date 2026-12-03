package ca.ets.log430.candronex.slice.adapter.out.reseau;

import ca.ets.log430.candronex.slice.domain.ConfigurationSlice;
import ca.ets.log430.candronex.slice.domain.IdentiteReseau;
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
import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Le délai de lecture est réellement appliqué par le transport configuré (pas un serveur simulé) :
 * un simulateur congestionné qui tarde à répondre rend la main au bout du délai, avec une issue INDÉTERMINÉ.
 */
class Open5GSAdapterDelaiTest {

    private static final IdentiteReseau ABONNE = new IdentiteReseau("208930000000150");
    private static final ConfigurationSlice C2 = new ConfigurationSlice(2, "000001", "dronecmd", 80, 1, "10 Mbps", "10 Mbps");
    private static final long DELAI_LECTURE_MS = 300;
    private static final long REPONSE_SLICE_MS = 3000;   // simulateur congestionné : bien plus long que le délai

    private HttpServer simulateur;
    private Open5GSAdapter reseau;

    @BeforeEach
    void demarrer() throws IOException {
        simulateur = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        simulateur.createContext("/sliceSpecification", ex -> repondre(ex, 200,
                "[{\"name\": \"commande-controle\", \"sst\": 2, \"sd\": \"000001\", \"dnn\": \"dronecmd\", \"fiveQi\": 80, \"arpPriority\": 1, \"uplink\": \"10 Mbps\", \"downlink\": \"10 Mbps\"}]"));
        simulateur.createContext("/drone", ex -> repondre(ex, 201, "{}"));
        simulateur.createContext("/slice", ex -> {
            try {
                Thread.sleep(REPONSE_SLICE_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            repondre(ex, 201, "{}");
        });
        simulateur.start();
        String url = "http://127.0.0.1:" + simulateur.getAddress().getPort();
        reseau = new Open5GSAdapter(RestClient.builder(), url, 1000, DELAI_LECTURE_MS);
    }

    @AfterEach
    void arreter() {
        simulateur.stop(0);
    }

    @Test
    void reponseTropLenteRendLaMainAuBoutDuDelaiAvecUneIssueIndeterminee() {
        Instant debut = Instant.now();

        var resultat = reseau.appliquer(ABONNE, C2);

        assertThat(resultat.issue()).isEqualTo(Issue.INDETERMINE);
        assertThat(Duration.between(debut, Instant.now())).isLessThan(Duration.ofMillis(REPONSE_SLICE_MS));
    }

    private static void repondre(HttpExchange echange, int statut, String json) throws IOException {
        byte[] corps = json.getBytes(StandardCharsets.UTF_8);
        echange.getResponseHeaders().set("Content-Type", "application/json");
        echange.sendResponseHeaders(statut, corps.length);
        echange.getResponseBody().write(corps);
        echange.close();
    }
}
