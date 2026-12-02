
package ca.ets.log430.candronex.commande.adapter.out.persistence;

import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.TimeUnit;

@Component
@ConditionalOnProperty(
        prefix = "candronex.outbox",
        name = "enabled",
        havingValue = "true"
)
public class OutboxPublisher {

    private static final Logger log =
            LoggerFactory.getLogger(OutboxPublisher.class);

    private final OutboxEventJpaRepository outbox;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final String topic;

    public OutboxPublisher(
            OutboxEventJpaRepository outbox,
            KafkaTemplate<String, String> kafkaTemplate,
            @Value("${candronex.outbox.topic}") String topic) {

        this.outbox = outbox;
        this.kafkaTemplate = kafkaTemplate;
        this.topic = topic;
    }

    @Scheduled(fixedDelayString =
            "${candronex.outbox.poll-delay-ms:5000}")
    public void publierEnAttente() {

        var evenements =
                outbox.findTop20ByPublishedAtIsNullOrderByCreatedAtAsc();

        for (var evenement : evenements) {

            try {
                // Le message est associé à une commande.
                ProducerRecord<String, String> message =
                        new ProducerRecord<>(
                                topic,
                                evenement.getCommandeId().toString(),
                                evenement.getPayload()
                        );

                // Identifiant stable pour détecter les doublons.
                message.headers().add(
                        "eventId",
                        evenement.getEventId().toString()
                                .getBytes(StandardCharsets.UTF_8)
                );

                // Attendre la confirmation de Kafka.
                kafkaTemplate.send(message)
                        .get(10, TimeUnit.SECONDS);

                // Kafka a confirmé : marquer comme publié.
                evenement.setPublishedAt(Instant.now());
                outbox.saveAndFlush(evenement);

                log.info("Evenement publie : {}",
                        evenement.getEventId());

            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.warn("Publication Kafka interrompue", e);
                return;

            } catch (Exception e) {
                log.warn(
                        "Publication impossible pour {}. Nouvel essai au prochain cycle.",
                        evenement.getEventId(),
                        e
                );
                return;
            }
        }
    }
}
