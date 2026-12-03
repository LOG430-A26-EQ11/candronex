package ca.ets.log430.candronex.slice.adapter.out.reseau;

import ca.ets.log430.candronex.slice.domain.ConfigurationSlice;
import ca.ets.log430.candronex.slice.domain.IdentiteReseau;
import ca.ets.log430.candronex.slice.domain.NetworkProvisioningPort;
import ca.ets.log430.candronex.slice.domain.ResultatProvisionnement;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;

import java.util.Objects;

/**
 * Instrumentation de l'appel réseau : décorateur placé juste autour de l'adaptateur, sous le garde-fou
 * ReseauBorne. Il mesure donc le temps réellement passé à parler au réseau, sans l'attente d'une place
 * (mesurée à part par ReseauBorne) : c'est la séparation des deux qui permet de choisir la limite N.
 *
 * Une Observation Micrometer produit la métrique candronex_reseau_provisionnement_seconds (histogramme :
 * P50/P95/P99, débit, taux d'erreur), étiquetée par adaptateur (mock | open5gs), snssai et issue
 * (SUCCES | ECHEC | INDETERMINE). Les traces, elles, viennent de l'agent OpenTelemetry : il trace déjà chaque
 * appel HTTP de l'adaptateur vers le simulateur (POST /drone, POST /slice) dans la trace de la commande.
 * L'Observation deviendrait aussi un span si un pont micrometer-tracing était ajouté (non retenu : doublon).
 * Étiquettes à faible cardinalité seulement : jamais l'IMSI (donnée sensible, et une série par drone).
 */
public class ReseauInstrumente implements NetworkProvisioningPort {

    static final String NOM = "candronex.reseau.provisionnement";

    private final NetworkProvisioningPort adaptateur;
    private final ObservationRegistry observations;
    private final String nomAdaptateur;

    public ReseauInstrumente(NetworkProvisioningPort adaptateur, ObservationRegistry observations, String nomAdaptateur) {
        this.adaptateur = Objects.requireNonNull(adaptateur, "adaptateur");
        this.observations = Objects.requireNonNull(observations, "observations");
        this.nomAdaptateur = Objects.requireNonNull(nomAdaptateur, "nomAdaptateur");
    }

    @Override
    public ResultatProvisionnement appliquer(IdentiteReseau abonne, ConfigurationSlice configuration) {
        Observation observation = Observation.createNotStarted(NOM, observations)
                .contextualName("reseau appliquer " + configuration.snssai())
                .lowCardinalityKeyValue("adaptateur", nomAdaptateur)
                .lowCardinalityKeyValue("snssai", configuration.snssai())
                .start();
        try (Observation.Scope ignored = observation.openScope()) {
            ResultatProvisionnement resultat = adaptateur.appliquer(abonne, configuration);
            observation.lowCardinalityKeyValue("issue", resultat.issue().name());
            return resultat;
        } catch (RuntimeException e) {
            // le contrat du port interdit les exceptions réseau ; une exception ici est un défaut, on la trace
            observation.lowCardinalityKeyValue("issue", "EXCEPTION");
            observation.error(e);
            throw e;
        } finally {
            observation.stop();
        }
    }

    NetworkProvisioningPort adaptateur() {
        return adaptateur;
    }
    @Override
    public ca.ets.log430.candronex.slice.domain.EtatConfigurationReseau verifier(
            IdentiteReseau abonne, ConfigurationSlice configuration) {
        return adaptateur.verifier(abonne, configuration);
    }

    @Override
    public ResultatProvisionnement retirer(IdentiteReseau abonne, ConfigurationSlice configuration) {
        return adaptateur.retirer(abonne, configuration);
    }
}
