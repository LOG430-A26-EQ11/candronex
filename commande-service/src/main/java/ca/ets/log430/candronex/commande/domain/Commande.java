package ca.ets.log430.candronex.commande.domain;

import ca.ets.log430.candronex.commun.domaine.ClientId;
import ca.ets.log430.candronex.commun.domaine.DonneeInvalideException;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Racine de l'agrégat Commande. Classe Java pure (ADR-0002).
 * On ne modifie jamais un élément directement : on passe par la commande,
 * ce qui garantit que l'état global reste cohérent avec les éléments.
 */
public class Commande {
    private final CommandeId id;
    private final ClientId clientId;
    private final CleIdempotence cleIdempotence;
    private final List<ElementCommande> elements;
    private final UUID flotteId;
    private final Instant acceptedAt;
    private final Instant submittedAt;

    private Commande(CommandeId id, ClientId clientId, CleIdempotence cle, List<ElementCommande> elements,
                     UUID flotteId, Instant submittedAt, Instant acceptedAt) {
        this.id = Objects.requireNonNull(id, "id");
        this.clientId = Objects.requireNonNull(clientId, "clientId");
        this.cleIdempotence = Objects.requireNonNull(cle, "cleIdempotence");
        this.elements = List.copyOf(elements);
        this.flotteId = flotteId;
        this.submittedAt = submittedAt;
        this.acceptedAt = acceptedAt;
    }

    /** UC-04 : règles de création d'une nouvelle commande. */
    public static Commande creer(ClientId clientId, CleIdempotence cle, List<ElementCommande> elements) {
        return creer(clientId, cle, elements, null, null, null);
    }

    public static Commande creer(ClientId clientId, CleIdempotence cle, List<ElementCommande> elements,
                                 UUID flotteId, Instant submittedAt, Instant acceptedAt) {
        if (elements == null || elements.isEmpty()) {
            throw new DonneeInvalideException("COMMANDE_VIDE", "Une commande doit contenir au moins un élément");
        }
        for (int i = 0; i < elements.size(); i++) {
            for (int j = i + 1; j < elements.size(); j++) {
                if (elements.get(i).viseLeMemeServiceQue(elements.get(j))) {
                    throw new ElementEnDoubleException();   // requête bien formée, mais incohérente : 422
                }
            }
        }
        return new Commande(CommandeId.nouveau(), clientId, cle, elements, flotteId, submittedAt, acceptedAt);
    }

    /** Recrée une commande existante depuis la persistance. */
    public static Commande reconstituer(CommandeId id, ClientId clientId, CleIdempotence cle,
                                        List<ElementCommande> elements) {
        return reconstituer(id, clientId, cle, elements, null, null, null);
    }

    public static Commande reconstituer(CommandeId id, ClientId clientId, CleIdempotence cle,
                                         List<ElementCommande> elements, UUID flotteId, Instant submittedAt, Instant acceptedAt) {
        return new Commande(id, clientId, cle, elements, flotteId, submittedAt, acceptedAt);
    }

    /** État global dérivé des éléments (§6.2) : jamais stocké, toujours recalculé. */
    public EtatCommande etat() {
        return calculerEtat(elements);
    }

    /**
     * Règles appliquées dans l'ordre, la première qui s'applique gagne.
     * Un échec n'est jamais masqué derrière un succès : C2 en ECHEC + IMAGERIE ACTIF = PARTIELLE.
     */
    static EtatCommande calculerEtat(List<ElementCommande> elements) {
        if (elements.stream().allMatch(e -> e.etat() == EtatElement.RECU)) return EtatCommande.RECUE;
        if (elements.stream().anyMatch(e -> e.etat().estEnTraitement())) return EtatCommande.EN_COURS;
        if (elements.stream().allMatch(e -> e.etat() == EtatElement.ACTIF)) return EtatCommande.COMPLETEE;
        if (elements.stream().allMatch(e -> e.etat().estRetire())) return EtatCommande.ANNULEE;
        boolean unActif = elements.stream().anyMatch(e -> e.etat() == EtatElement.ACTIF);
        boolean unEchecOuRetire = elements.stream()
                .anyMatch(e -> e.etat() == EtatElement.ECHEC || e.etat().estRetire());
        if (unActif && unEchecOuRetire) return EtatCommande.PARTIELLE;
        return EtatCommande.ECHOUEE;
    }

    /**
     * L'état d'un élément reflète celui de son service dans l'inventaire (slice-service, §6.2).
     * Un élément sans service connu garde son état (RECU : activation pas encore acceptée).
     */
    public void refleterEtatsDesServices(Map<ElementId, EtatElement> etats) {
        elements.forEach(e -> {
            EtatElement etat = etats.get(e.id());
            if (etat != null) e.refleter(etat);
        });
    }

    public boolean appartientA(ClientId client) {
        return clientId.equals(client);
    }

    public UUID flotteId() { return flotteId; }
    /** Envoi de l'ordre selon l'horloge du client (UC-17) : facultatif, sert à la mesure et jamais à une règle. */
    public Instant submittedAt() { return submittedAt; }
    public Instant acceptedAt() { return acceptedAt; }
    public CommandeId id() { return id; }
    public ClientId clientId() { return clientId; }
    public CleIdempotence cleIdempotence() { return cleIdempotence; }
    public List<ElementCommande> elements() { return elements; }
}
