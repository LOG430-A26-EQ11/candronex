package ca.ets.log430.candronex.slice.adapter.out.reseau;

import ca.ets.log430.candronex.slice.domain.ConfigurationSlice;
import ca.ets.log430.candronex.slice.domain.IdentiteReseau;
import ca.ets.log430.candronex.slice.domain.NetworkProvisioningPort;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * NETWORK_ADAPTER choisit l'adaptateur du NetworkProvisioningPort sans toucher au domaine. Le port injecté
 * est toujours la chaîne ReseauBorne → ReseauInstrumente → adaptateur choisi, et ses métriques sont publiées.
 */
class SelectionAdaptateurReseauTest {

    private final SimpleMeterRegistry metriques = new SimpleMeterRegistry();

    private final ApplicationContextRunner contexte = new ApplicationContextRunner()
            .withUserConfiguration(ReseauConfig.class, MockOpen5GSAdapter.class)
            .withBean(MockReseauEtat.class, () -> org.mockito.Mockito.mock(MockReseauEtat.class))
            .withBean(MeterRegistry.class, () -> metriques)
            .withBean(ObservationRegistry.class, () -> {
                ObservationRegistry registre = ObservationRegistry.create();
                registre.observationConfig().observationHandler(new DefaultMeterObservationHandler(metriques));
                return registre;
            })
            .withPropertyValues(
                    "candronex.reseau.concurrence-max=8",
                    "candronex.mock.latence-min-ms=0",
                    "candronex.mock.latence-max-ms=0",
                    "candronex.mock.taux-echec=0.0",
                    "candronex.mock.delai-attente-ms=1000");

    private static NetworkProvisioningPort adaptateurDerriere(NetworkProvisioningPort port) {
        ReseauBorne borne = (ReseauBorne) port;
        return ((ReseauInstrumente) borne.adaptateur()).adaptateur();
    }

    @Test
    void sansVariableLeMockEstActifDerriereLesDecorateurs() { // défaut : les mesures UC-17 tournent sur le mock
        contexte.run(ctx -> {
            assertThat(ctx).hasSingleBean(MockOpen5GSAdapter.class).doesNotHaveBean(Open5GSAdapter.class);
            NetworkProvisioningPort port = ctx.getBean(NetworkProvisioningPort.class);
            assertThat(adaptateurDerriere(port)).isInstanceOf(MockOpen5GSAdapter.class);
            assertThat(((ReseauBorne) port).concurrenceMax()).isEqualTo(8);
        });
    }

    @Test
    void valeurMockActiveLeMock() {
        contexte.withPropertyValues("candronex.reseau.adaptateur=mock")
                .run(ctx -> assertThat(ctx).hasSingleBean(MockOpen5GSAdapter.class));
    }

    @Test
    void laGraineDuMockEstOptionnelle() { // MOCK_GRAINE absente ou vide = hasard libre, comme en Phase 2
        for (String graine : new String[]{"", "42"}) {
            contexte.withPropertyValues("candronex.mock.graine=" + graine)
                    .run(ctx -> assertThat(ctx).hasSingleBean(MockOpen5GSAdapter.class));
        }
        contexte.withPropertyValues("candronex.mock.graine=abc").run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void valeurOpen5gsRemplaceLeMockParLeVraiAdaptateurDerriereLesMemesDecorateurs() {
        contexte.withUserConfiguration(Open5GSAdapter.class)
                .withBean(RestClient.Builder.class, RestClient::builder)
                .withPropertyValues("candronex.reseau.adaptateur=open5gs", "candronex.open5gs.url=http://simulateur",
                        "candronex.open5gs.delai-connexion-ms=2000", "candronex.open5gs.delai-lecture-ms=5000")
                .run(ctx -> {
                    assertThat(ctx).hasSingleBean(Open5GSAdapter.class).doesNotHaveBean(MockOpen5GSAdapter.class);
                    assertThat(adaptateurDerriere(ctx.getBean(NetworkProvisioningPort.class)))
                            .isInstanceOf(Open5GSAdapter.class);
                });
    }

    @Test
    void unAppelPublieAttenteLatenceReseauEtSaturation() {
        contexte.withPropertyValues("candronex.reseau.adaptateur=mock").run(ctx -> {
            ctx.getBean(NetworkProvisioningPort.class).appliquer(new IdentiteReseau("208930000000401"),
                    new ConfigurationSlice(2, "000001", "dronecmd", 80, 1, "10 Mbps", "10 Mbps"));

            assertThat(metriques.get("candronex.reseau.attente").tag("adaptateur", "mock").timer().count()).isEqualTo(1);
            assertThat(metriques.get(ReseauInstrumente.NOM).tags("adaptateur", "mock", "issue", "SUCCES").timer().count())
                    .isEqualTo(1);
            assertThat(metriques.get("candronex.reseau.concurrence.max").gauge().value()).isEqualTo(8);
            assertThat(metriques.get("candronex.reseau.appels.en.cours").gauge().value()).isZero();
        });
    }
}
