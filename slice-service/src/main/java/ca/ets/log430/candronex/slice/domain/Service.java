package ca.ets.log430.candronex.slice.domain;

import ca.ets.log430.candronex.commun.domaine.ClientId;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * Racine de l'agrégat Service : un service de connectivité instancié pour un drone (inventaire, TMF638).
 * Il n'y a pas d'agrégat Activation : activer, c'est faire parcourir à ce service son cycle de vie (TMF640).
 * Classe Java pure : chaque transition du diagramme d'état (§6.2) est une méthode, toute autre est refusée.
 * L'heure est fournie par l'appelant : le domaine ne dépend d'aucune horloge, ce qui le rend testable.
 */
public class Service {
    private final ServiceId id;
    private final OrigineCommande origine;
    private final ClientId clientId;
    private final DroneId droneId;
    private final String typeService;
    private final ConfigurationSlice configuration;
    private final Instant acceptedAt;
    private EtatService etat;
    private Instant activatedAt;
    private Instant completedAt;
    private String causeEchec;

    private Service(ServiceId id, OrigineCommande origine, ClientId clientId, DroneId droneId, String typeService,
                    ConfigurationSlice configuration, Instant acceptedAt, EtatService etat,
                    Instant activatedAt, Instant completedAt, String causeEchec) {
        this.id = Objects.requireNonNull(id, "id");
        this.origine = Objects.requireNonNull(origine, "origine");
        this.clientId = Objects.requireNonNull(clientId, "clientId");
        this.droneId = Objects.requireNonNull(droneId, "droneId");
        this.typeService = Objects.requireNonNull(typeService, "typeService");
        this.configuration = Objects.requireNonNull(configuration, "configuration");
        this.acceptedAt = Objects.requireNonNull(acceptedAt, "acceptedAt");
        this.etat = Objects.requireNonNull(etat, "etat");
        this.activatedAt = activatedAt;
        this.completedAt = completedAt;
        this.causeEchec = causeEchec;
    }

    /** [*] -> EN_ATTENTE : demande d'activation acceptée. acceptedAt vient de la commande (mesure du P95). */
    public static Service demander(OrigineCommande origine, ClientId clientId, DroneId droneId, String typeService,
                                   ConfigurationSlice configuration, Instant acceptedAt) {
        return new Service(ServiceId.nouveau(), origine, clientId, droneId, typeService, configuration,
                acceptedAt, EtatService.EN_ATTENTE, null, null, null);
    }

    /** Recrée un service existant depuis la persistance, sans réappliquer les règles. */
    public static Service reconstituer(ServiceId id, OrigineCommande origine, ClientId clientId, DroneId droneId,
                                       String typeService, ConfigurationSlice configuration, Instant acceptedAt,
                                       EtatService etat, Instant activatedAt, Instant completedAt,
                                       String causeEchec) {
        return new Service(id, origine, clientId, droneId, typeService, configuration,
                acceptedAt, etat, activatedAt, completedAt, causeEchec);
    }

    /**
     * EN_ATTENTE -> EN_ACTIVATION, juste avant l'appel au réseau.
     * Seule transition qui autorise un appel au réseau, et possible une seule fois : pas de configuration en double.
     */
    public void demarrerActivation() {
        exigerEtat(EtatService.EN_ATTENTE, "démarrer l'activation");
        etat = EtatService.EN_ACTIVATION;
    }

    /** EN_ACTIVATION -> ACTIF : le réseau a confirmé la configuration. */
    public void confirmerActivation(Instant maintenant) {
        exigerEtat(EtatService.EN_ACTIVATION, "confirmer l'activation");
        etat = EtatService.ACTIF;
        activatedAt = Objects.requireNonNull(maintenant, "maintenant");
        completedAt = maintenant;
    }

    /**
     * EN_ATTENTE -> ECHEC (drone introuvable) ou EN_ACTIVATION -> ECHEC (erreur réseau, réseau injoignable).
     * Échec certain : aucune configuration n'a été appliquée.
     */
    public void echouer(String cause, Instant maintenant) {
        if (etat != EtatService.EN_ATTENTE && etat != EtatService.EN_ACTIVATION) {
            throw new TransitionInvalideException(etat, "faire échouer");
        }
        etat = EtatService.ECHEC;
        causeEchec = Objects.requireNonNull(cause, "cause");
        completedAt = Objects.requireNonNull(maintenant, "maintenant");
    }

    /** EN_ACTIVATION -> ECHEC_INDETERMINE : délai dépassé, la configuration a peut-être été appliquée. */
    public void marquerIndetermine(String cause, Instant maintenant) {
        exigerEtat(EtatService.EN_ACTIVATION, "marquer comme indéterminé");
        etat = EtatService.ECHEC_INDETERMINE;
        causeEchec = Objects.requireNonNull(cause, "cause");
        completedAt = Objects.requireNonNull(maintenant, "maintenant");
    }

    /** Reprise explicite, jamais déclenchée par un doublon de la demande initiale. */
    public void reprendre() {
        if (etat != EtatService.ECHEC && etat != EtatService.ECHEC_INDETERMINE)
            throw new TransitionInvalideException(etat, "reprendre");
        etat = EtatService.EN_ACTIVATION;
        causeEchec = null;
        activatedAt = null;
        completedAt = null;
    }

    public void annulerSansReseau(Instant maintenant) {
        if (etat != EtatService.EN_ATTENTE && etat != EtatService.ECHEC)
            throw new TransitionInvalideException(etat, "annuler sans réseau");
        etat = EtatService.ANNULE;
        causeEchec = null;
        completedAt = Objects.requireNonNull(maintenant);
    }

    public void confirmerCompensation(Instant maintenant) {
        if (etat != EtatService.ACTIF && etat != EtatService.ECHEC_INDETERMINE
                && etat != EtatService.EN_ACTIVATION && etat != EtatService.ECHEC_COMPENSATION)
            throw new TransitionInvalideException(etat, "compenser");
        etat = EtatService.COMPENSE;
        causeEchec = null;
        completedAt = Objects.requireNonNull(maintenant);
    }

    public void echouerCompensation(String cause, Instant maintenant) {
        if (etat != EtatService.ACTIF && etat != EtatService.ECHEC_INDETERMINE
                && etat != EtatService.EN_ACTIVATION && etat != EtatService.ECHEC_COMPENSATION)
            throw new TransitionInvalideException(etat, "échouer la compensation");
        etat = EtatService.ECHEC_COMPENSATION;
        causeEchec = Objects.requireNonNull(cause);
        completedAt = Objects.requireNonNull(maintenant);
    }

    /** Délai d'activation (activatedAt - acceptedAt), connu seulement une fois le service actif. */
    public Optional<Duration> delaiActivation() {
        return Optional.ofNullable(activatedAt).map(fin -> Duration.between(acceptedAt, fin));
    }

    public boolean appartientA(ClientId client) {
        return clientId.equals(client);
    }

    private void exigerEtat(EtatService attendu, String operation) {
        if (etat != attendu) {
            throw new TransitionInvalideException(etat, operation);
        }
    }

    public ServiceId id() { return id; }
    public OrigineCommande origine() { return origine; }
    public ClientId clientId() { return clientId; }
    public DroneId droneId() { return droneId; }
    public String typeService() { return typeService; }
    public ConfigurationSlice configuration() { return configuration; }
    public Instant acceptedAt() { return acceptedAt; }
    public EtatService etat() { return etat; }
    public Optional<Instant> activatedAt() { return Optional.ofNullable(activatedAt); }
    /** Fin du traitement, quelle que soit l'issue (ACTIF, ECHEC, ECHEC_INDETERMINE) ; la dernière d'un ordre est sa fin. */
    public Optional<Instant> completedAt() { return Optional.ofNullable(completedAt); }
    public Optional<String> causeEchec() { return Optional.ofNullable(causeEchec); }
}
