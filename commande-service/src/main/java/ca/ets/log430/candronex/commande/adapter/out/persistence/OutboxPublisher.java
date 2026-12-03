package ca.ets.log430.candronex.commande.adapter.out.persistence;

import ca.ets.log430.candronex.commun.ContexteTraceOutbox;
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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Publie les evenements Outbox par lot, sans perdre la confirmation Kafka.
 * Un echec Kafka laisse l'evenement en attente. Un crash apres l'ACK
 * Kafka mais avant la sauvegarde SQL peut creer un doublon, traite
 * par l'idempotence du consommateur (semantique at-least-once).
 * Le lot reste verrouillé pendant la publication pour éviter sa reprise simultanée.
 */
@Component
@ConditionalOnProperty(prefix = "candronex.outbox", name = "enabled", havingValue = "true")
public class OutboxPublisher {
    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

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

    private record Envoi(
            OutboxEventJpaEntity evenement,
            CompletableFuture<?> confirmation) {}

    @Scheduled(fixedDelayString = "${candronex.outbox.poll-delay-ms:5000}")
    @org.springframework.transaction.annotation.Transactional
    public void publierEnAttente() {
        var evenements = outbox.findTop100ByPublishedAtIsNullOrderByCreatedAtAsc();
        if (evenements.isEmpty()) {
            return;
        }

        // Soumettre les envois AVANT d'attendre les confirmations.
        // L'ordre d'emission par cle Kafka est conserve dans le producer.
        List<Envoi> envois = new ArrayList<>(evenements.size());
        for (var evenement : evenements) {
            try {
                String cleKafka = evenement.getKafkaKey() != null
                        ? evenement.getKafkaKey()
                        : evenement.getCommandeId().toString();
                var message = new ProducerRecord<>(topic, cleKafka, evenement.getPayload());
                message.headers().add("eventId",
                        evenement.getEventId().toString().getBytes(StandardCharsets.UTF_8));
                try (var contexte = ContexteTraceOutbox.restaurer(evenement.getPayload())) {
                    envois.add(new Envoi(evenement, kafkaTemplate.send(message)));
                }
            } catch (RuntimeException e) {
                log.warn("Envoi Kafka impossible pour {} : nouvel essai au prochain cycle",
                        evenement.getEventId(), e);
            }
        }

        List<OutboxEventJpaEntity> confirmes = new ArrayList<>(envois.size());
        for (var envoi : envois) {
            try {
                envoi.confirmation().get(10, TimeUnit.SECONDS);
                confirmes.add(envoi.evenement());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.warn("Publication Kafka interrompue : evenements non valides relances au prochain cycle", e);
                break;
            } catch (Exception e) {
                log.warn("Confirmation Kafka impossible pour {} : nouvel essai au prochain cycle",
                        envoi.evenement().getEventId(), e);
            }
        }

        // Une seule transaction SQL marque uniquement les evenements ACK par Kafka.
        // Si cette transaction echoue, ils seront retentes (at-least-once).
        if (!confirmes.isEmpty()) {
            Instant confirmeLe = Instant.now();
            confirmes.forEach(evenement -> evenement.setPublishedAt(confirmeLe));
            outbox.saveAllAndFlush(confirmes);
            log.info("Outbox publiee : {} / {} evenements confirmes", confirmes.size(), evenements.size());
        }
    }
}
