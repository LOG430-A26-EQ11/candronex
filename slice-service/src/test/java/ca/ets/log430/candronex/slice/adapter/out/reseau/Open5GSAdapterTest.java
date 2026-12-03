package ca.ets.log430.candronex.slice.adapter.out.reseau;

import ca.ets.log430.candronex.slice.domain.ConfigurationSlice;
import ca.ets.log430.candronex.slice.domain.IdentiteReseau;
import ca.ets.log430.candronex.slice.domain.ResultatProvisionnement.Issue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadRequest;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** L'adaptateur traduit appliquer(...) en appels REST au simulateur : catalogue, enregistrement du drone, slice. */
class Open5GSAdapterTest {

    private static final String URL = "http://simulateur";
    private static final IdentiteReseau ABONNE = new IdentiteReseau("208930000000150");
    // Catalogue aligné sur le cœur (V3__aligner_catalogue_reseau.sql) : S-NSSAI, DNN et QoS identiques
    private static final ConfigurationSlice C2 = new ConfigurationSlice(2, "000001", "dronecmd", 80, 1, "10 Mbps", "10 Mbps");
    private static final String CATALOGUE = """
            [{"name": "commande-controle", "sst": 2, "sd": "000001", "dnn": "dronecmd", "fiveQi": 80, "arpPriority": 1, "uplink": "10 Mbps", "downlink": "10 Mbps"},
             {"name": "imagerie", "sst": 1, "sd": "000002", "dnn": "droneimg", "fiveQi": 9, "arpPriority": 8, "uplink": "50 Mbps", "downlink": "200 Mbps"}]""";

    private MockRestServiceServer simulateur;
    private Open5GSAdapter reseau;

    @BeforeEach
    void preparer() {
        RestClient.Builder builder = RestClient.builder();
        simulateur = MockRestServiceServer.bindTo(builder).build();
        reseau = new Open5GSAdapter(builder, URL);
    }

    private void catalogue() {
        simulateur.expect(requestTo(URL + "/sliceSpecification?limit=100"))
                .andRespond(withSuccess(CATALOGUE, MediaType.APPLICATION_JSON));
    }

    @Test
    void enregistreLeDronePuisCreeLaSliceRetrouveeParSonSnssai() {
        catalogue();
        simulateur.expect(requestTo(URL + "/drone")).andExpect(method(HttpMethod.POST))
                .andExpect(content().json("{\"imsi\": \"208930000000150\"}"))
                .andRespond(withStatus(HttpStatus.CREATED));
        simulateur.expect(requestTo(URL + "/slice")).andExpect(method(HttpMethod.POST))
                .andExpect(content().json("{\"drone\": \"208930000000150\", \"sliceSpecification\": \"commande-controle\"}"))
                .andRespond(withStatus(HttpStatus.CREATED));

        assertThat(reseau.appliquer(ABONNE, C2).issue()).isEqualTo(Issue.SUCCES);
        simulateur.verify();
    }

    @Test
    void droneDejaEnregistreNEmpechePasLaCreationDeLaSlice() { // 2e slice du même drone : /drone répond 409
        catalogue();
        simulateur.expect(requestTo(URL + "/drone")).andRespond(withStatus(HttpStatus.CONFLICT));
        simulateur.expect(requestTo(URL + "/slice")).andRespond(withStatus(HttpStatus.CREATED));

        assertThat(reseau.appliquer(ABONNE, C2).issue()).isEqualTo(Issue.SUCCES);
        simulateur.verify();
    }

    @Test
    void snssaiAbsentDuCatalogueEstUnEchecSansAppelAuReseau() {
        catalogue();
        ConfigurationSlice inconnue = new ConfigurationSlice(3, "0000FF", "x", 9, 8, "1 Mbps", "1 Mbps");

        var resultat = reseau.appliquer(ABONNE, inconnue);

        assertThat(resultat.issue()).isEqualTo(Issue.ECHEC);
        assertThat(resultat.cause()).contains("3-0000FF");
        simulateur.verify();   // aucun POST /drone ni /slice
    }

    @Test
    void qosDifferenteDuReseauEstUnEchecExpliciteSansEcriture() {
        // Ancien catalogue (avant V3) : même S-NSSAI, mais le cœur appliquerait dronecmd/5QI 80, pas c2/5QI 7
        catalogue();
        ConfigurationSlice ancienC2 = new ConfigurationSlice(2, "000001", "c2", 7, 2, "20 Mbps", "20 Mbps");

        var resultat = reseau.appliquer(ABONNE, ancienC2);

        assertThat(resultat.issue()).isEqualTo(Issue.ECHEC);
        assertThat(resultat.cause()).contains("dnn c2 ≠ dronecmd", "5QI 7 ≠ 80", "ARP 2 ≠ 1", "AMBR montant");
        simulateur.verify();   // aucun POST /drone ni /slice : rien n'est écrit dans Open5GS
    }

    @Test
    void debitsComparesSansTenirCompteDesEspacesNiDeLaCasse() {
        var reseauSpec = new Open5GSAdapter.SpecificationDto("commande-controle", 2, "000001", "dronecmd", 80, 1, "10 Mbps", "10 Mbps");
        var demandee = new ConfigurationSlice(2, "000001", "dronecmd", 80, 1, "10mbps", "10 MBPS");

        assertThat(Open5GSAdapter.ecarts(demandee, reseauSpec)).isEmpty();
    }

    /** Catalogue lu et drone enregistré : on arrive à POST /slice, seul appel qui écrit dans Open5GS. */
    private void jusquAuPostSlice() {
        catalogue();
        simulateur.expect(requestTo(URL + "/drone")).andRespond(withStatus(HttpStatus.CREATED));
    }

    @Test
    void sliceDejaPresenteEstUnSuccesIdempotent() { // événement rejoué ou reprise UC-10 : aucun double effet
        jusquAuPostSlice();
        simulateur.expect(requestTo(URL + "/slice")).andRespond(withStatus(HttpStatus.CONFLICT));

        assertThat(reseau.appliquer(ABONNE, C2).issue()).isEqualTo(Issue.SUCCES);
    }

    @Test
    void refusDuSimulateurEstUnEchecCertain() {
        jusquAuPostSlice();
        simulateur.expect(requestTo(URL + "/slice")).andRespond(withBadRequest());

        var resultat = reseau.appliquer(ABONNE, C2);

        assertThat(resultat.issue()).isEqualTo(Issue.ECHEC);
        assertThat(resultat.cause()).contains("400");
    }

    @Test
    void erreurServeurPendantLaCreationEstIndeterminee() { // le simulateur a peut-être écrit dans Open5GS avant d'échouer
        jusquAuPostSlice();
        simulateur.expect(requestTo(URL + "/slice")).andRespond(withServerError());

        assertThat(reseau.appliquer(ABONNE, C2).issue()).isEqualTo(Issue.INDETERMINE);
    }

    @Test
    void reponsePerduePendantLaCreationEstIndeterminee() {
        jusquAuPostSlice();
        simulateur.expect(requestTo(URL + "/slice")).andRespond(withException(new SocketTimeoutException("Read timed out")));

        assertThat(reseau.appliquer(ABONNE, C2).issue()).isEqualTo(Issue.INDETERMINE);
    }

    @Test
    void connexionRefuseePendantLaCreationEstUnEchecCertain() { // la requête n'est jamais partie
        jusquAuPostSlice();
        simulateur.expect(requestTo(URL + "/slice")).andRespond(withException(new ConnectException("Connection refused")));

        var resultat = reseau.appliquer(ABONNE, C2);

        assertThat(resultat.issue()).isEqualTo(Issue.ECHEC);
        assertThat(resultat.cause()).contains("injoignable");
    }

    @Test
    void delaiDeConnexionDepasseEstUnEchecCertain() { // le simulateur n'a jamais reçu la requête
        jusquAuPostSlice();
        simulateur.expect(requestTo(URL + "/slice")).andRespond(withException(new HttpConnectTimeoutException("connect timed out")));

        assertThat(reseau.appliquer(ABONNE, C2).issue()).isEqualTo(Issue.ECHEC);
    }

    @Test
    void delaiDeLectureDepasseEstIndetermine() {
        jusquAuPostSlice();
        simulateur.expect(requestTo(URL + "/slice")).andRespond(withException(new HttpTimeoutException("request timed out")));

        assertThat(reseau.appliquer(ABONNE, C2).issue()).isEqualTo(Issue.INDETERMINE);
    }

    @Test
    void erreurAvantLaCreationEstToujoursUnEchecCertain() { // POST /drone n'écrit rien dans Open5GS
        catalogue();
        simulateur.expect(requestTo(URL + "/drone")).andRespond(withException(new SocketTimeoutException("Read timed out")));

        assertThat(reseau.appliquer(ABONNE, C2).issue()).isEqualTo(Issue.ECHEC);
        simulateur.verify();   // aucun POST /slice
    }

    @Test
    void catalogueIndisponibleEstUnEchecCertain() {
        simulateur.expect(requestTo(URL + "/sliceSpecification?limit=100")).andRespond(withServerError());

        assertThat(reseau.appliquer(ABONNE, C2).issue()).isEqualTo(Issue.ECHEC);
        simulateur.verify();
    }

    @Test
    void leCatalogueNEstLuQuUneFois() {
        catalogue();
        simulateur.expect(requestTo(URL + "/drone")).andRespond(withStatus(HttpStatus.CREATED));
        simulateur.expect(requestTo(URL + "/slice")).andRespond(withStatus(HttpStatus.CREATED));
        simulateur.expect(requestTo(URL + "/drone")).andRespond(withStatus(HttpStatus.CONFLICT));
        simulateur.expect(requestTo(URL + "/slice")).andRespond(withStatus(HttpStatus.CREATED));

        reseau.appliquer(ABONNE, C2);
        reseau.appliquer(ABONNE, C2);
        simulateur.verify();
    }
    @Test
    void verifiePuisRetireUneSliceSansOuvrirDeSession() {
        catalogue();
        String recherche = URL + "/slice?drone=208930000000150&sliceSpecification=commande-controle";
        String cible = "[{\"id\":\"slice-150-c2\"}]";
        simulateur.expect(requestTo(recherche)).andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(cible, MediaType.APPLICATION_JSON));
        simulateur.expect(requestTo(recherche)).andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(cible, MediaType.APPLICATION_JSON));
        simulateur.expect(requestTo(URL + "/slice/slice-150-c2")).andExpect(method(HttpMethod.DELETE))
                .andRespond(withStatus(HttpStatus.NO_CONTENT));
        simulateur.expect(requestTo(recherche)).andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

        assertThat(reseau.verifier(ABONNE, C2))
                .isEqualTo(ca.ets.log430.candronex.slice.domain.EtatConfigurationReseau.APPLIQUEE);
        assertThat(reseau.retirer(ABONNE, C2).issue()).isEqualTo(Issue.SUCCES);
        assertThat(reseau.retirer(ABONNE, C2).issue()).isEqualTo(Issue.SUCCES);
        simulateur.verify();
    }
}
