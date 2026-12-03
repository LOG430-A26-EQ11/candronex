package ca.ets.log430.candronex.commande.application;

import java.util.List;
import java.util.UUID;

/** L'identifiant de flotte est nul pour une commande de drone ordinaire. */
public record PasserCommandeCommand(
        String clientId, String cleIdempotence, List<Element> elements, UUID flotteId) {
    public PasserCommandeCommand(String clientId, String cleIdempotence, List<Element> elements) {
        this(clientId, cleIdempotence, elements, null);
    }
    public record Element(String droneId, String typeService) {}
}
