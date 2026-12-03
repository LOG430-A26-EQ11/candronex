package ca.ets.log430.candronex.commande.application;

import ca.ets.log430.candronex.catalogue.api.CatalogueFacade;
import ca.ets.log430.candronex.catalogue.api.SpecificationDto;
import ca.ets.log430.candronex.commande.domain.*;
import ca.ets.log430.candronex.commun.domaine.ClientId;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Service applicatif de la commande. Coordonne UC-04 puis déclenche UC-06 :
 * idempotence, vérification du drone (drone-service, par port), copie des caractéristiques
 * (catalogue), création par l'agrégat, puis demande d'activation de chaque élément (slice-service, par port).
 */
@Service
public class CommandeService {
    private static final Logger log = LoggerFactory.getLogger(CommandeService.class);
    static final String CLE_MDC_COMMANDE = "commandeId";   // retiré en fin de requête par CorrelationIdFilter

    private final CommandeRepository commandeRepository;
    private final VerificationDronePort verificationDrone;
    private final CatalogueFacade catalogueFacade;
    private final ActivationPort activation;
    private final Clock horloge;

    @Value("${candronex.activation.mode:REST}")
    private String modeActivation = "REST";

    public CommandeService(CommandeRepository commandeRepository,
                           VerificationDronePort verificationDrone,
                           CatalogueFacade catalogueFacade,
                           ActivationPort activation,
                           Clock horloge) {
        this.commandeRepository = commandeRepository;
        this.verificationDrone = verificationDrone;
        this.catalogueFacade = catalogueFacade;
        this.activation = activation;
        this.horloge = horloge;
    }

    /** UC-04 : commander les services d'un drone ; UC-06 est déclenché pour chaque élément. */
    public ResultatCommande passer(PasserCommandeCommand commande) {
        return passer(new ClientId(commande.clientId()), new CleIdempotence(commande.cleIdempotence()),
                null, null, List.of(), () -> commande.elements() == null ? List.of() : commande.elements());
    }

    ResultatCommande passerOrdreFlotte(String clientId, String cle, UUID flotteId, Instant submittedAt,
                                       List<String> typesService,
                                       Supplier<List<PasserCommandeCommand.Element>> construireElements) {
        return passer(new ClientId(clientId), new CleIdempotence(cle), flotteId, submittedAt, typesService,
                construireElements);
    }

    private ResultatCommande passer(ClientId clientId, CleIdempotence cle, UUID flotteId, Instant submittedAt,
                                     List<String> typesService,
                                     Supplier<List<PasserCommandeCommand.Element>> construireElements) {
        Optional<Commande> existante = commandeRepository.trouverParCle(clientId, cle);
        if (existante.isPresent()) {
            return rejouer(existante.get(), flotteId, typesService, construireElements);
        }

        List<PasserCommandeCommand.Element> demandes = construireElements.get();

        Set<DroneId> dronesVerifies = new java.util.HashSet<>();
        List<ElementCommande> elements = demandes.stream()
                .map(demande -> creerElement(clientId, demande, dronesVerifies))
                .toList();

        Commande nouvelle = Commande.creer(clientId, cle, elements, flotteId, submittedAt, horloge.instant());
        Commande enregistree = commandeRepository.enregistrerSiAbsent(nouvelle);
        if (!enregistree.id().equals(nouvelle.id())) {
            // Deux requêtes simultanées avec la même clé : l'autre a été enregistrée la première
            return rejouer(enregistree, flotteId, typesService, () -> demandes);
        }
        MDC.put(CLE_MDC_COMMANDE, nouvelle.id().valeur().toString());
        log.info("[application] commande créée commandeId={} elements={} etat={}",
                nouvelle.id().valeur(), elements.size(), nouvelle.etat());

        if ("REST".equalsIgnoreCase(modeActivation)) {
            demanderActivations(nouvelle);   // UC-06, après l'enregistrement : la commande existe même si slice est indisponible
        }

        return new ResultatCommande(nouvelle, true);
    }

    /**
     * Rejeu : même clé ET même contenu -> la commande existante (200).
     * La demande d'activation est renvoyée : elle est idempotente côté slice-service,
     * et permet de rattraper une activation qui n'avait pas pu être demandée.
     * Même clé mais contenu différent -> 409 : ce n'est pas un rejeu, c'est une erreur du client.
     */
    private ResultatCommande rejouer(Commande existante, UUID flotteId, List<String> typesService,
                                     Supplier<List<PasserCommandeCommand.Element>> construireElements) {
        MDC.put(CLE_MDC_COMMANDE, existante.id().valeur().toString());
        boolean memeDemande = flotteId == null
                ? existante.flotteId() == null && memeContenu(existante, construireElements.get())
                : flotteId.equals(existante.flotteId()) && memesServices(existante, typesService);
        if (!memeDemande) {
            log.warn("[application] clé d'idempotence réutilisée avec un contenu différent commandeId={}",
                    existante.id().valeur());
            throw new CleIdempotenceReutiliseeException();
        }
        log.info("[application] rejeu détecté, commande existante commandeId={}", existante.id().valeur());

        if ("REST".equalsIgnoreCase(modeActivation)) {
            demanderActivations(existante);
        }

        return new ResultatCommande(existante, false);
    }

    private static boolean memesServices(Commande existante, List<String> typesService) {
        Set<String> services = existante.elements().stream()
                .map(element -> element.typeService().valeur())
                .collect(Collectors.toSet());
        return typesService.size() == services.size() && services.equals(Set.copyOf(typesService));
    }

    /** Même contenu = mêmes couples (drone, service), dans n'importe quel ordre. */
    private static boolean memeContenu(Commande existante, List<PasserCommandeCommand.Element> demandes) {
        Set<List<String>> demandees = demandes.stream()
                .map(d -> List.of(d.droneId(), d.typeService()))
                .collect(Collectors.toSet());
        Set<List<String>> enregistrees = existante.elements().stream()
                .map(e -> List.of(e.droneId().valeur(), e.typeService().valeur()))
                .collect(Collectors.toSet());
        return demandes.size() == existante.elements().size() && demandees.equals(enregistrees);
    }

    /** UC-06, étape 1 : demander l'activation de chaque élément ; acceptedAt marque le début de la mesure du P95. */
    private void demanderActivations(Commande commande) {
        Instant acceptedAt = commande.acceptedAt() == null ? horloge.instant() : commande.acceptedAt();
        Map<ElementId, EtatElement> etats = new HashMap<>();
        for (ElementCommande element : commande.elements()) {
            activation.demanderActivation(commande.clientId(), commande.id(), element, acceptedAt)
                    .ifPresentOrElse(
                            etat -> etats.put(element.id(), etat),
                            () -> log.warn("[application] activation non demandée (slice-service indisponible) elementId={}",
                                    element.id().valeur()));
        }
        commande.refleterEtatsDesServices(etats);
    }

    private ElementCommande creerElement(ClientId clientId, PasserCommandeCommand.Element demande,
                                          Set<DroneId> dronesVerifies) {
        DroneId droneId = new DroneId(demande.droneId());
        TypeService type = new TypeService(demande.typeService());

        // Flux 2a et 2b : le drone doit exister, appartenir au client et être actif (drone-service)
        if (!"KAFKA".equalsIgnoreCase(modeActivation) || dronesVerifies.add(droneId)) {
            DroneVerifie drone = verificationDrone.verifier(clientId, droneId)
                    .orElseThrow(() -> new DroneNonTrouveException(droneId));
            if (!drone.estActif()) {
                throw new DroneNonEligibleException(droneId, drone.statut());
            }
        }

        // Flux 3a : le service doit exister ; ses caractéristiques sont COPIÉES (figées)
        SpecificationDto spec = catalogueFacade.trouverSpecification(type.valeur())
                .orElseThrow(() -> new ServiceInconnuException(type));
        CaracteristiquesFigees caracteristiques = new CaracteristiquesFigees(
                spec.sst(), spec.sd(), spec.dnn(), spec.fiveQi(), spec.arp(),
                spec.ambrMontant(), spec.ambrDescendant());

        return ElementCommande.nouveau(droneId, type, caracteristiques);
    }

    /** Consultation d'une commande, toujours filtrée par client ; l'état des éléments vient de l'inventaire. */
    public Commande consulter(String clientId, String commandeId) {
        CommandeId id = CommandeId.depuis(commandeId);
        return consulter(clientId, id, null);
    }

    public Commande consulterOrdreFlotte(String clientId, UUID flotteId, UUID ordreId) {
        return consulter(clientId, new CommandeId(ordreId), flotteId);
    }

    private Commande consulter(String clientId, CommandeId id, UUID flotteId) {
        MDC.put(CLE_MDC_COMMANDE, id.valeur().toString());
        Commande commande = commandeRepository.trouver(new ClientId(clientId), id)
                .filter(resultat -> flotteId == null || flotteId.equals(resultat.flotteId()))
                .orElseThrow(() -> new CommandeIntrouvableException(id));
        if ("KAFKA".equalsIgnoreCase(modeActivation)) return commande;
        activation.etatsDesElements(commande.clientId(), commande.id())
                .ifPresentOrElse(commande::refleterEtatsDesServices,
                        () -> log.warn("[application] inventaire indisponible : état des éléments non actualisé commandeId={}",
                                id.valeur()));
        return commande;
    }
}
