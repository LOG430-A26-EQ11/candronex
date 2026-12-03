package ca.ets.log430.candronex.slice.adapter.out.event;

import ca.ets.log430.candronex.slice.domain.Service;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public class ActivationOutboxWriter {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public ActivationOutboxWriter(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    public void enregistrer(Service service) {

        String eventType = switch (service.etat()) {
            case EN_ACTIVATION -> "ServiceConfigurationStarted";
            case ACTIF -> "ServiceConfigure";
            case ECHEC -> "ServiceConfigurationEchouee";
            case ECHEC_INDETERMINE -> "ServiceConfigurationIndeterminee";
            case ANNULE -> "ServiceConfigurationAnnulee";
            case COMPENSE -> "ServiceConfigurationRemoved";
            case ECHEC_COMPENSATION -> "ServiceCompensationEchouee";
            default -> throw new IllegalArgumentException(
                    "Le service n'a pas encore de résultat final");
        };

        UUID eventId = UUID.randomUUID();

        var evenement = ResultatActivationPayload.depuis(service, eventId);

        try {
            jdbc.update("UPDATE service SET revision_resultat=revision_resultat+1 WHERE id=?", service.id().valeur());
            Long revision = jdbc.queryForObject("SELECT revision_resultat FROM service WHERE id=?", Long.class, service.id().valeur());
            com.fasterxml.jackson.databind.node.ObjectNode corps = mapper.valueToTree(evenement);
            corps.put("revision", revision);
            corps.put("tentative", jdbc.queryForObject("SELECT tentative FROM service WHERE id=?",
                    Integer.class, service.id().valeur()));
            corps.put("eventType", eventType);
            corps.put("schemaVersion", 1);
            corps.put("traceId", org.slf4j.MDC.get("traceId"));
            corps.put("causationId", org.slf4j.MDC.get("causationId"));
            service.completedAt().ifPresent(date -> corps.put("completedAt", date.toString()));
            corps.put("occurredAt", java.time.Instant.now().toString());
            corps.put("producer", "slice-service");
            corps.put("correlationId", service.origine().commandeId().toString());
            String payload = mapper.writeValueAsString(corps);

            jdbc.update("""
                    INSERT INTO outbox_activation
                    (id, service_id, event_type, payload, kafka_key)
                    VALUES (?, ?, ?, CAST(? AS jsonb), ?)
                    """,
                    eventId,
                    service.id().valeur(),
                    eventType,
                    payload,
                    service.droneId().valeur()
            );

        } catch (JsonProcessingException e) {
            throw new IllegalStateException(
                    "Impossible de construire l'événement d'activation", e);
        }
    }
}