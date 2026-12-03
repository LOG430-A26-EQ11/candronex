package ca.ets.log430.candronex.slice.adapter.out.event;

import ca.ets.log430.candronex.slice.domain.Service;
import java.time.Instant;
import java.util.UUID;

public record ResultatActivationPayload(
        UUID eventId,
        UUID serviceId,
        UUID commandeId,
        UUID elementId,
        String clientId,
        String droneId,
        String typeService,
        String etatConfiguration,
        Instant acceptedAt,
        Instant activatedAt,
        String erreur
) {
    public static ResultatActivationPayload depuis(
            Service service, UUID eventId) {

        return new ResultatActivationPayload(
                eventId,
                service.id().valeur(),
                service.origine().commandeId(),
                service.origine().elementId(),
                service.clientId().valeur(),
                service.droneId().valeur(),
                service.typeService(),
                service.etat().name(),
                service.acceptedAt(),
                service.activatedAt().orElse(null),
                service.causeEchec().orElse(null)
        );
    }
}