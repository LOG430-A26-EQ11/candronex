package ca.ets.log430.candronex.slice.adapter.out.reseau;

import ca.ets.log430.candronex.slice.domain.NetworkProvisioningPort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;

/** NETWORK_ADAPTER choisit l'adaptateur du NetworkProvisioningPort sans toucher au domaine. */
class SelectionAdaptateurReseauTest {

    private final ApplicationContextRunner contexte = new ApplicationContextRunner()
            .withUserConfiguration(MockOpen5GSAdapter.class)
            .withPropertyValues(
                    "candronex.mock.latence-min-ms=0",
                    "candronex.mock.latence-max-ms=0",
                    "candronex.mock.taux-echec=0.0",
                    "candronex.mock.delai-attente-ms=1000");

    @Test
    void sansVariableLeMockEstActif() { // défaut : les mesures UC-17 tournent sur le mock
        contexte.run(ctx -> assertThat(ctx).hasSingleBean(NetworkProvisioningPort.class)
                .getBean(NetworkProvisioningPort.class).isInstanceOf(MockOpen5GSAdapter.class));
    }

    @Test
    void valeurMockActiveLeMock() {
        contexte.withPropertyValues("candronex.reseau.adaptateur=mock")
                .run(ctx -> assertThat(ctx).hasSingleBean(MockOpen5GSAdapter.class));
    }

    @Test
    void valeurOpen5gsRemplaceLeMockParLeVraiAdaptateur() {
        contexte.withUserConfiguration(Open5GSAdapter.class)
                .withBean(RestClient.Builder.class, RestClient::builder)
                .withPropertyValues("candronex.reseau.adaptateur=open5gs", "candronex.open5gs.url=http://simulateur",
                        "candronex.open5gs.delai-connexion-ms=2000", "candronex.open5gs.delai-lecture-ms=5000")
                .run(ctx -> assertThat(ctx).hasSingleBean(NetworkProvisioningPort.class)
                        .getBean(NetworkProvisioningPort.class).isInstanceOf(Open5GSAdapter.class));
    }
}
