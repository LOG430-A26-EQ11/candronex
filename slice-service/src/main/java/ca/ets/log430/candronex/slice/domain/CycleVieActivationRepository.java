package ca.ets.log430.candronex.slice.domain;

import java.util.List;
import java.util.UUID;
import java.time.Instant;

public interface CycleVieActivationRepository {
    Service verrouiller(ServiceId id);
    void associerIdentite(ServiceId service, IdentiteReseau identite);
    void verrouillerDrone(Service service);
    void incrementerTentative(ServiceId id);
    boolean enregistrerEvenement(UUID eventId, UUID elementId);
    boolean dejaTraite(UUID eventId, UUID elementId);
    boolean activationExpiree(ServiceId id, Instant limite);
    List<ServiceId> activationsExpirees(Instant limite);
    boolean autreAssociationPotentielle(Service service);
}
