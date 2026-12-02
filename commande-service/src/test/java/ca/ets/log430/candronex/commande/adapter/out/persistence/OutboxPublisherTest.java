
package ca.ets.log430.candronex.commande.adapter.out.persistence;

import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OutboxPublisherTest {

    @Mock
    private OutboxEventJpaRepository outbox;

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    @Mock
    private OutboxEventJpaEntity evenement;

    @Test
    void marqueEvenementPublieApresConfirmationKafka() {

        preparerEvenement();

        // Simuler une confirmation de Kafka
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.completedFuture(null));

        OutboxPublisher publisher =
                new OutboxPublisher(
                        outbox, kafkaTemplate, "commande-events"
                );

        publisher.publierEnAttente();

        // Vérifier la publication et la mise à jour SQL
        verify(kafkaTemplate).send(any(ProducerRecord.class));
        verify(evenement).setPublishedAt(any(Instant.class));
        verify(outbox).saveAndFlush(evenement);
    }

    @Test
    void conserveEvenementSiKafkaEchoue() {

        preparerEvenement();

        // Simuler une panne Kafka
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(
                        new RuntimeException("Kafka indisponible")
                ));

        OutboxPublisher publisher =
                new OutboxPublisher(
                        outbox, kafkaTemplate, "commande-events"
                );

        publisher.publierEnAttente();

        // Aucune date de publication enregistrée
        verify(evenement, never())
                .setPublishedAt(any(Instant.class));

        verify(outbox, never())
                .saveAndFlush(any());
    }

    private void preparerEvenement() {

        when(outbox.findTop20ByPublishedAtIsNullOrderByCreatedAtAsc())
                .thenReturn(List.of(evenement));

        when(evenement.getEventId())
                .thenReturn(UUID.randomUUID());

        when(evenement.getCommandeId())
                .thenReturn(UUID.randomUUID());

        when(evenement.getPayload())
                .thenReturn("{\"test\":true}");
    }
}
