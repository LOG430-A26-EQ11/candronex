package ca.ets.log430.candronex.slice.adapter.out.reseau;

import ca.ets.log430.candronex.slice.domain.ConfigurationSlice;
import ca.ets.log430.candronex.slice.domain.IdentiteReseau;
import ca.ets.log430.candronex.slice.domain.ResultatProvisionnement;
import ca.ets.log430.candronex.slice.domain.ResultatProvisionnement.Issue;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Chaque appel réseau est mesuré avec son issue ; l'IMSI n'apparaît jamais dans les étiquettes. */
class ReseauInstrumenteTest {

    private static final IdentiteReseau ABONNE = new IdentiteReseau("208930000000501");
    private static final ConfigurationSlice C2 = new ConfigurationSlice(2, "000001", "dronecmd", 80, 1, "10 Mbps", "10 Mbps");

    private SimpleMeterRegistry metriques;
    private ObservationRegistry observations;

    @BeforeEach
    void preparer() {
        metriques = new SimpleMeterRegistry();
        observations = ObservationRegistry.create();
        observations.observationConfig().observationHandler(new DefaultMeterObservationHandler(metriques));
    }

    @Test
    void lIssueEtLaSliceEtiquettentLaLatence() {
        var reseau = new ReseauInstrumente((a, c) -> ResultatProvisionnement.echec("refus"), observations, "open5gs");

        assertThat(reseau.appliquer(ABONNE, C2).issue()).isEqualTo(Issue.ECHEC);   // le résultat passe tel quel

        assertThat(metriques.get(ReseauInstrumente.NOM)
                .tags("adaptateur", "open5gs", "snssai", "2-000001", "issue", "ECHEC").timer().count()).isEqualTo(1);
    }

    @Test
    void uneExceptionEstMesureeEtPropagee() { // le port ne doit pas lever : si cela arrive, c'est un défaut visible
        var reseau = new ReseauInstrumente((a, c) -> { throw new IllegalStateException("bogue"); }, observations, "mock");

        assertThatThrownBy(() -> reseau.appliquer(ABONNE, C2)).isInstanceOf(IllegalStateException.class);

        assertThat(metriques.get(ReseauInstrumente.NOM).tag("issue", "EXCEPTION").timer().count()).isEqualTo(1);
    }

    @Test
    void lImsiNEstJamaisUneEtiquette() { // donnée sensible, et une série temporelle par drone ferait exploser Prometheus
        new ReseauInstrumente((a, c) -> ResultatProvisionnement.succes(), observations, "mock").appliquer(ABONNE, C2);

        assertThat(metriques.getMeters()).flatExtracting(m -> m.getId().getTags())
                .noneMatch(t -> t.getValue().contains("208930000000501"));
        assertThat(metriques.getMeters()).extracting(Meter::getId).isNotEmpty();
    }
}
