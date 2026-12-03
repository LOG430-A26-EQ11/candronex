package ca.ets.log430.candronex.slice.application;

import ca.ets.log430.candronex.commun.domaine.ClientId;
import ca.ets.log430.candronex.slice.domain.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;
import org.slf4j.MDC;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

@org.springframework.stereotype.Service
public class CycleVieActivationService {
    private final ServiceRepository inventaire;
    private final CycleVieActivationRepository cycle;
    private final IdentiteReseauPort identites;
    private final NetworkProvisioningPort reseau;
    private final Clock horloge;
    private final long expirationMs;

    public CycleVieActivationService(ServiceRepository inventaire, CycleVieActivationRepository cycle,
            IdentiteReseauPort identites, NetworkProvisioningPort reseau, Clock horloge,
            @Value("${candronex.kafka.activation-expiration-ms:120000}") long expirationMs) {
        this.inventaire = inventaire; this.cycle = cycle; this.identites = identites;
        this.reseau = reseau; this.horloge = horloge; this.expirationMs = expirationMs;
    }

    public Instant limite() { return horloge.instant().minusMillis(expirationMs); }

    @Transactional(readOnly = true)
    public boolean dejaTraite(UUID eventId, UUID elementId) { return cycle.dejaTraite(eventId, elementId); }

    @Transactional
    public void memoriser(UUID eventId, UUID elementId) { cycle.enregistrerEvenement(eventId, elementId); }

    @Transactional
    public void traiter(UUID eventId, String action, DemanderActivationCommand d) {
        if (!action.equals("RepriseConfigurationDemandee") && !action.equals("AnnulationConfigurationDemandee"))
            throw new IllegalArgumentException("Action inconnue " + action);
        if (!cycle.enregistrerEvenement(eventId, d.elementId())) return;
        OrigineCommande origine = new OrigineCommande(d.commandeId(), d.elementId());
        var existant = inventaire.trouverParOrigine(origine);
        // Une reprise ne crée pas un service qui n'a jamais été activé.
        if (existant.isEmpty() && action.equals("RepriseConfigurationDemandee")) return;
        // L'annulation peut arriver avant l'événement nominal : conserver un état ANNULE durable.
        Service service = existant.orElseGet(() -> inventaire.enregistrerSiAbsent(Service.demander(origine,
                new ClientId(d.clientId()), new DroneId(d.droneId()), d.typeService(),
                new ConfigurationSlice(d.sst(), d.sd(), d.dnn(), d.fiveQi(), d.arp(), d.ambrMontant(), d.ambrDescendant()), d.acceptedAt())));
        service = cycle.verrouiller(service.id());
        if (!service.appartientA(new ClientId(d.clientId())) || !service.droneId().valeur().equals(d.droneId())
                || !service.typeService().equals(d.typeService())) throw new IllegalArgumentException("Contexte d'élément incohérent");
        cycle.verrouillerDrone(service);
        MDC.put("commandeId", d.commandeId().toString());
        try {
            if (action.equals("RepriseConfigurationDemandee")) reprendre(service); else annuler(service);
        } finally { MDC.remove("commandeId"); }
    }

    public void associerIdentite(ServiceId service, IdentiteReseau identite) {
        cycle.associerIdentite(service, identite);
    }

    @Transactional
    public void terminerActivationInitiale(ServiceId id, Runnable activation) {
        Service service = cycle.verrouiller(id);
        if (service.etat() == EtatService.EN_ACTIVATION && !cycle.activationExpiree(id, limite())) {
            cycle.verrouillerDrone(service);
            activation.run();
        }
    }

    private void reprendre(Service s) {
        if (s.etat() != EtatService.ECHEC && s.etat() != EtatService.ECHEC_INDETERMINE) {
            if (s.etat() != EtatService.EN_ATTENTE && s.etat() != EtatService.EN_ACTIVATION) {
                inventaire.sauvegarderAvecResultat(s);
            }
            return;
        }
        s.reprendre();
        cycle.incrementerTentative(s.id());
        inventaire.sauvegarderAvecResultat(s);
        java.util.Optional<IdentiteReseau> abonne;
        try { abonne = identites.resoudre(s.clientId(), s.droneId()); }
        catch (IdentiteReseauIndisponibleException e) {
            s.marquerIndetermine("Identité réseau indisponible avant reprise", horloge.instant());
            inventaire.sauvegarderAvecResultat(s); return;
        }
        if (abonne.isEmpty()) s.marquerIndetermine("Drone introuvable ou non actif : état réseau non vérifiable", horloge.instant());
        else {
            // Vérifier même après un échec certain : le processus a pu mourir après un effet réseau.
            cycle.associerIdentite(s.id(), abonne.get());
            switch (reseau.verifier(abonne.get(), s.configuration())) {
                case APPLIQUEE -> s.confirmerActivation(horloge.instant());
                case ABSENTE -> terminer(s, reseau.appliquer(abonne.get(), s.configuration()));
                case INDETERMINEE -> s.marquerIndetermine("Vérification réseau impossible avant reprise", horloge.instant());
            }
        }
        inventaire.sauvegarderAvecResultat(s);
    }

    private void annuler(Service s) {
        switch (s.etat()) {
            case ANNULE, COMPENSE -> { }
            case EN_ATTENTE, ECHEC -> s.annulerSansReseau(horloge.instant());
            case ACTIF, ECHEC_INDETERMINE, ECHEC_COMPENSATION, EN_ACTIVATION -> {
                if (s.etat() == EtatService.EN_ACTIVATION && !cycle.activationExpiree(s.id(), limite()))
                    throw new IllegalStateException("Activation en cours : compensation différée");
                if (cycle.autreAssociationPotentielle(s)) {
                    s.echouerCompensation("Retrait refusé : autre association potentielle sur cette slice", horloge.instant());
                } else {
                    var abonne = identites.resoudre(s.clientId(), s.droneId());
                    if (abonne.isEmpty()) s.echouerCompensation("Identité réseau introuvable", horloge.instant());
                    else {
                        var resultat = reseau.retirer(abonne.get(), s.configuration());
                        if (resultat.issue() == ResultatProvisionnement.Issue.SUCCES) s.confirmerCompensation(horloge.instant());
                        else s.echouerCompensation(resultat.cause(), horloge.instant());
                    }
                }
            }
        }
        inventaire.sauvegarderAvecResultat(s);
    }

    /** Réconciliation d'une activation orpheline. Seul un état réseau certain autorise la reprise. */
    @Transactional
    public void recuperer(ServiceId id) {
        Service s = cycle.verrouiller(id);
        if (s.etat() != EtatService.EN_ACTIVATION || !cycle.activationExpiree(id, limite())) return;
        cycle.verrouillerDrone(s);
        MDC.put("commandeId", s.origine().commandeId().toString());
        try {
            var abonne = identites.resoudre(s.clientId(), s.droneId());
            if (abonne.isEmpty()) s.marquerIndetermine("Identité introuvable après interruption", horloge.instant());
            else switch (verifierApresInterruption(s, abonne.get())) {
                case APPLIQUEE -> s.confirmerActivation(horloge.instant());
                case ABSENTE -> terminer(s, reseau.appliquer(abonne.get(), s.configuration()));
                case INDETERMINEE -> s.marquerIndetermine("État réseau inconnu après interruption", horloge.instant());
            }
            inventaire.sauvegarderAvecResultat(s);
        } finally { MDC.remove("commandeId"); }
    }

    private EtatConfigurationReseau verifierApresInterruption(Service service, IdentiteReseau identite) {
        cycle.associerIdentite(service.id(), identite);
        return reseau.verifier(identite, service.configuration());
    }

    private void terminer(Service s, ResultatProvisionnement r) {
        switch (r.issue()) {
            case SUCCES -> s.confirmerActivation(horloge.instant());
            case ECHEC -> s.echouer(r.cause(), horloge.instant());
            case INDETERMINE -> s.marquerIndetermine(r.cause(), horloge.instant());
        }
    }
}
