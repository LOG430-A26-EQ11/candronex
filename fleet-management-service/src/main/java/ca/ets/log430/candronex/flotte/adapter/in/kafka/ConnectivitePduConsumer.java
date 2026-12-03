package ca.ets.log430.candronex.flotte.adapter.in.kafka;

import ca.ets.log430.candronex.flotte.adapter.out.persistence.SessionsPduWriter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.UUID;

@Component
@ConditionalOnProperty(name = "candronex.pdu.enabled", havingValue = "true")
public class ConnectivitePduConsumer {
    private final SessionsPduWriter sessions;
    private final ObjectMapper json;

    public ConnectivitePduConsumer(SessionsPduWriter sessions, ObjectMapper json) {
        this.sessions = sessions;
        this.json = json;
    }

    @KafkaListener(topics = "${candronex.pdu.topic:pdu-session-events}", groupId = "candronex-fleet-pdu-v1",
            properties = "bootstrap.servers=${candronex.pdu.bootstrap:kafka:19092}", concurrency = "1")
    public void recevoir(String message) throws Exception {
        var evenement = json.readTree(message);
        String etat = switch (evenement.path("event").asText()) {
            case "PDU_SES_EST" -> "CONNECTED";
            case "PDU_SES_REL" -> "DISCONNECTED";
            default -> null;
        };
        if (etat == null || !evenement.hasNonNull("sessionId")) return;
        String imsi = evenement.path("supi").asText().replaceFirst("^imsi-", "");
        String dnn = evenement.path("dnn").asText();
        if (!imsi.matches("[0-9]{15}") || !dnn.matches("[A-Za-z0-9.-]{1,100}")) {
            throw new IllegalArgumentException("Identité PDU invalide");
        }
        var debut = OffsetDateTime.parse(evenement.path("sessionStartedAt").asText());
        var observation = OffsetDateTime.parse(evenement.path("timeStamp").asText());
        if (observation.isBefore(debut)) throw new IllegalArgumentException("Horodatages PDU incohérents");
        sessions.enregistrer(UUID.fromString(evenement.path("eventId").asText()), imsi, dnn,
                UUID.fromString(evenement.path("sessionId").asText()),
                debut, observation, etat);
    }
}
