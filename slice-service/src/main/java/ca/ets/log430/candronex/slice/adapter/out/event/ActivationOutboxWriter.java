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
            case ACTIF -> "ServiceConfigure";
            case ECHEC -> "ServiceConfigurationEchouee";
            case ECHEC_INDETERMINE -> "ServiceConfigurationIndeterminee";
            default -> throw new IllegalArgumentException(
                    "Le service n'a pas encore de résultat final");
        };

        UUID eventId = UUID.randomUUID();

        var evenement = ResultatActivationPayload.depuis(service, eventId);

        try {
            String payload = mapper.writeValueAsString(evenement);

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