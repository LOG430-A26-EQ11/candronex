package ca.ets.log430.candronex.flotte.adapter.in.kafka;

import ca.ets.log430.candronex.flotte.adapter.out.persistence.ProjectionFlotteWriter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.time.Instant;

/** Projections CQRS alimentées par les événements des deux microservices. */
@Component
@ConditionalOnProperty(prefix = "candronex.kafka", name = "consumer-enabled", havingValue = "true")
public class SuiviEvenementsKafka {
    private final ProjectionFlotteWriter projection;
    private final ObjectMapper json;

    public SuiviEvenementsKafka(ProjectionFlotteWriter projection, ObjectMapper json) {
        this.projection = projection;
        this.json = json;
    }

    @KafkaListener(topics = "${candronex.kafka.commande-topic}", groupId = "candronex-fleet-projection-commandes-v1")
    public void commandeAcceptee(String message) throws Exception {
        JsonNode event = json.readTree(message);
        String type = event.path("eventType").asText("");
        if (!type.isEmpty() && !type.equals("CommandeAcceptee")) return;
        JsonNode flotte = event.path("flotteId");
        if (flotte.isMissingNode() || flotte.isNull() || flotte.asText().isBlank()) {
            return; // Commande individuelle : n'est pas un ordre de flotte.
        }
        UUID commandeId = UUID.fromString(event.path("commandeId").asText());
        UUID flotteId = UUID.fromString(flotte.asText());
        String clientId = event.path("clientId").asText();
        int total = event.path("totalElements").asInt();
        if (total <= 0 || !event.path("elements").isArray()) {
            throw new IllegalArgumentException("CommandeAcceptee invalide pour une flotte");
        }
        for (JsonNode element : event.path("elements")) {
            if (event.hasNonNull("acceptedAt")) {
                projection.enregistrerElement(commandeId, flotteId, clientId, total,
                        UUID.fromString(element.path("elementId").asText()), element.path("droneId").asText(),
                        element.path("typeService").asText(), date(event, "acceptedAt"));
                continue;
            }
            projection.enregistrerElement(
                    commandeId, flotteId, clientId, total,
                    UUID.fromString(element.path("elementId").asText()),
                    element.path("droneId").asText(),
                    element.path("typeService").asText());
        }
    }

    @KafkaListener(topics = "${candronex.kafka.activation-topic}", groupId = "candronex-fleet-projection-activation-v1")
    public void resultatActivation(String message) throws Exception {
        JsonNode e = json.readTree(message);
        if (e.hasNonNull("revision")) {
            projection.enregistrerResultat(UUID.fromString(e.path("eventId").asText()),
                    UUID.fromString(e.path("commandeId").asText()), UUID.fromString(e.path("elementId").asText()),
                    e.path("clientId").asText(), e.path("etatConfiguration").asText(),
                    e.path("erreur").isNull() ? null : e.path("erreur").asText(), e.path("revision").asLong(), date(e, "activatedAt"), date(e, "completedAt"),
                    e.path("empreinteReseau").asText(null), e.path("dnn").asText(null));
            return;
        }
        projection.enregistrerResultat(
                UUID.fromString(e.path("eventId").asText()),
                UUID.fromString(e.path("commandeId").asText()),
                UUID.fromString(e.path("elementId").asText()),
                e.path("clientId").asText(),
                e.path("etatConfiguration").asText(),
                e.path("erreur").isNull() ? null : e.path("erreur").asText());
    }
    private static Instant date(JsonNode message, String champ) {
        return message.hasNonNull(champ) ? Instant.parse(message.path(champ).asText()) : null;
    }
}
