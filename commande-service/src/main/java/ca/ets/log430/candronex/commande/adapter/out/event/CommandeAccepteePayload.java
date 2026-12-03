
package ca.ets.log430.candronex.commande.adapter.out.event;

import ca.ets.log430.candronex.commande.domain.Commande;
import ca.ets.log430.candronex.commande.domain.CaracteristiquesFigees;

import java.util.List;
import java.util.UUID;
import java.time.Instant;

public record CommandeAccepteePayload(
        UUID commandeId,
        String clientId,
        Instant acceptedAt,
        List<Element> elements,
        UUID flotteId,
        int totalElements
) {

    /** Compatibilité avec les anciens producteurs/tests. */
    public CommandeAccepteePayload(UUID commandeId, String clientId, Instant acceptedAt, List<Element> elements) {
        this(commandeId, clientId, acceptedAt, elements, null, elements.size());
    }

    public static CommandeAccepteePayload depuis(Commande commande) {
        return depuis(commande, Instant.now());
    }

    public static CommandeAccepteePayload depuis(Commande commande, Instant acceptedAt) {
        List<Element> elements = commande.elements().stream()
                .map(e -> new Element(
                        e.id().valeur(),
                        e.droneId().valeur(),
                        e.typeService().valeur(),
                        e.caracteristiques()
                ))
                .toList();

        return new CommandeAccepteePayload(
                commande.id().valeur(),
                commande.clientId().valeur(),
                acceptedAt,
                elements
        );
    }

    public record Element(
            UUID elementId,
            String droneId,
            String typeService,
            CaracteristiquesFigees caracteristiques
    ) {
    }
}
