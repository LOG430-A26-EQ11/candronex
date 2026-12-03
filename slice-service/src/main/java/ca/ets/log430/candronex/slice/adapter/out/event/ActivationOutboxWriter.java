package ca.ets.log430.candronex.slice.adapter.out.event;

import ca.ets.log430.candronex.commun.ContexteTraceOutbox;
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
            var etatPersistant = jdbc.queryForMap("""
                    UPDATE service SET revision_resultat=revision_resultat+1 WHERE id=?
                    RETURNING revision_resultat, tentative, empreinte_reseau
                    """, service.id().valeur());
            com.fasterxml.jackson.databind.node.ObjectNode corps = mapper.valueToTree(evenement);
            corps.put("revision", ((Number) etatPersistant.get("revision_resultat")).longValue());
            corps.put("tentative", ((Number) etatPersistant.get("tentative")).intValue());
            if (service.etat() == ca.ets.log430.candronex.slice.domain.EtatService.ACTIF) {
                corps.put("empreinteReseau", (String) etatPersistant.get("empreinte_reseau"));
                corps.put("dnn", service.configuration().dnn());
            }
            corps.put("eventType", eventType);
            corps.put("schemaVersion", 1);
            corps.put("traceId", org.slf4j.MDC.get("traceId"));
            corps.put("causationId", org.slf4j.MDC.get("causationId"));
            service.completedAt().ifPresent(date -> corps.put("completedAt", date.toString()));
            corps.put("occurredAt", java.time.Instant.now().toString());
            corps.put("producer", "slice-service");
            corps.put("correlationId", service.origine().commandeId().toString());
            ContexteTraceOutbox.enregistrer(corps);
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