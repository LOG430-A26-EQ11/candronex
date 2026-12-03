
package ca.ets.log430.candronex.slice.adapter.out.event;

import ca.ets.log430.candronex.commun.ContexteTraceOutbox;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Component
@EnableScheduling
@ConditionalOnProperty(
        prefix = "candronex.activation-outbox",
        name = "enabled",
        havingValue = "true"
)
public class ActivationOutboxPublisher {

    private static final Logger log =
            LoggerFactory.getLogger(ActivationOutboxPublisher.class);

    private final JdbcTemplate jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final String topic;

    public ActivationOutboxPublisher(
            JdbcTemplate jdbc,
            KafkaTemplate<String, String> kafka,
            @Value("${candronex.activation-outbox.topic:candronex.activation.v1}")
            String topic) {

        this.jdbc = jdbc;
        this.kafka = kafka;
        this.topic = topic;
    }

    private record Evenement(
            UUID id,
            String eventType,
            String kafkaKey,
            String payload
    ) {}

    @Scheduled(fixedDelayString =
            "${candronex.activation-outbox.poll-delay-ms:250}")
    @org.springframework.transaction.annotation.Transactional
    public void publierEnAttente() {

        List<Evenement> evenements = jdbc.query("""
                SELECT id, event_type, kafka_key,
                       payload::text AS payload
                FROM outbox_activation
                WHERE published_at IS NULL
                ORDER BY created_at, id
                LIMIT 250 FOR UPDATE SKIP LOCKED
                """,
                (rs, numero) -> new Evenement(
                        rs.getObject("id", UUID.class),
                        rs.getString("event_type"),
                        rs.getString("kafka_key"),
                        rs.getString("payload")
                )
        );

        if (evenements.isEmpty()) return;
        jdbc.batchUpdate("UPDATE outbox_activation SET attempts=attempts+1 WHERE id=?",
                evenements.stream().map(e -> new Object[]{e.id()}).toList());

        record Envoi(Evenement evenement, java.util.concurrent.CompletableFuture<?> confirmation) {}
        List<Envoi> envois = new java.util.ArrayList<>();
        for (Evenement evenement : evenements) {
            try {
                var message = new ProducerRecord<String,String>(topic, evenement.kafkaKey(), evenement.payload());
                message.headers().add("eventId", evenement.id().toString().getBytes(StandardCharsets.UTF_8));
                message.headers().add("eventType", evenement.eventType().getBytes(StandardCharsets.UTF_8));
                try (var contexte = ContexteTraceOutbox.restaurer(evenement.payload())) {
                    envois.add(new Envoi(evenement, kafka.send(message)));
                }
            } catch (RuntimeException e) {
                log.warn("[Outbox] Envoi à reprendre id={}", evenement.id(), e);
            }
        }
        List<Object[]> confirmes = new java.util.ArrayList<>();
        for (Envoi envoi : envois) {
            try {
                envoi.confirmation().get(10, TimeUnit.SECONDS);
                confirmes.add(new Object[]{envoi.evenement().id()});
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                log.warn("[Outbox] Confirmation à reprendre id={}", envoi.evenement().id(), e);
            }
        }
        if (!confirmes.isEmpty()) {
            jdbc.batchUpdate("UPDATE outbox_activation SET published_at=CURRENT_TIMESTAMP WHERE id=? AND published_at IS NULL", confirmes);
            log.info("[Outbox] {} / {} événements confirmés", confirmes.size(), evenements.size());
        }
    }
}
