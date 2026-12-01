package ca.ets.log430.candronex.slice.adapter.out.reseau;

import ca.ets.log430.candronex.slice.domain.NetworkProvisioningPort;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.observation.ObservationRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import java.util.concurrent.TimeUnit;

/**
 * Câblage du port réseau. L'adaptateur choisi par NETWORK_ADAPTER (bean « adaptateurReseau », mock ou Open5GS)
 * est enveloppé par deux décorateurs ; le domaine ne voit que le port :
 *
 *   ActivationService → ReseauBorne (verrou par drone, N places, attente mesurée)
 *                     → ReseauInstrumente (latence et issue de l'appel réseau, span)
 *                     → adaptateur
 */
@Configuration
public class ReseauConfig {
    private static final Logger log = LoggerFactory.getLogger(ReseauConfig.class);

    /** Nom commun aux deux adaptateurs ; un seul existe à la fois (@ConditionalOnProperty). */
    public static final String ADAPTATEUR = "adaptateurReseau";

    @Bean
    @Primary
    ReseauBorne reseauBorne(@Qualifier(ADAPTATEUR) NetworkProvisioningPort adaptateur,
                            @Value("${candronex.reseau.adaptateur:mock}") String nomAdaptateur,
                            @Value("${candronex.reseau.concurrence-max}") int concurrenceMax,
                            ObservationRegistry observations,
                            MeterRegistry metriques) {
        log.info("[adapter.out] ReseauBorne adaptateur={} concurrenceMax={}",
                adaptateur.getClass().getSimpleName(), concurrenceMax);

        Timer attente = Timer.builder("candronex.reseau.attente")
                .description("Attente avant l'appel réseau : verrou du drone puis place libre (saturation)")
                .tag("adaptateur", nomAdaptateur)
                .register(metriques);
        ReseauBorne borne = new ReseauBorne(new ReseauInstrumente(adaptateur, observations, nomAdaptateur),
                concurrenceMax, nanos -> attente.record(nanos, TimeUnit.NANOSECONDS));

        Gauge.builder("candronex.reseau.appels.en.cours", borne, ReseauBorne::appelsEnCours)
                .description("Appels en cours vers le réseau (places occupées)").register(metriques);
        Gauge.builder("candronex.reseau.appels.en.attente", borne, ReseauBorne::appelsEnAttente)
                .description("Appels qui attendent une place").register(metriques);
        Gauge.builder("candronex.reseau.concurrence.max", borne, ReseauBorne::concurrenceMax)
                .description("Limite N d'appels simultanés vers le réseau").register(metriques);
        return borne;
    }
}
