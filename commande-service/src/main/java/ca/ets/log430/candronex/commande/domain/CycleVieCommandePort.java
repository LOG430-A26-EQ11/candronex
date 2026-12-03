package ca.ets.log430.candronex.commande.domain;

import java.util.List;
import java.util.UUID;

public interface CycleVieCommandePort {
    record Demande(UUID commandeId, String clientId, String cle, String action, List<UUID> elements, String motif) {}
    record Acceptation(UUID demandeId, int elements, boolean nouvelle) {}
    Acceptation soumettre(Demande demande);
}
