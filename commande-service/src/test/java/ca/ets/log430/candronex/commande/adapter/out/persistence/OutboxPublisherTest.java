package ca.ets.log430.candronex.commande.adapter.out.persistence;

import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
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

    @Mock private OutboxEventJpaRepository outbox;
    @Mock private KafkaTemplate<String, String> kafkaTemplate;
    @Mock private OutboxEventJpaEntity evenement;

    @Test
    void marqueEvenementPublieApresConfirmationKafka() {
        preparerEvenement();
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.completedFuture(null));

        new OutboxPublisher(outbox, kafkaTemplate, "commande-events").publierEnAttente();

        verify(kafkaTemplate).send(any(ProducerRecord.class));
        verify(evenement).setPublishedAt(any(Instant.class));
        verify(outbox).saveAllAndFlush(List.of(evenement));
    }

    @Test
    void conserveEvenementSiKafkaEchoue() {
        preparerEvenement();
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("Kafka indisponible")));

        new OutboxPublisher(outbox, kafkaTemplate, "commande-events").publierEnAttente();

        verify(evenement, never()).setPublishedAt(any(Instant.class));
        verify(outbox, never()).saveAllAndFlush(any());
    }

    @Test
    void soumetToutLeLotAvantDeMarquerLaPublication() {
        OutboxEventJpaEntity second = mock(OutboxEventJpaEntity.class);
        when(outbox.findTop100ByPublishedAtIsNullOrderByCreatedAtAsc())
                .thenReturn(List.of(evenement, second));
        when(evenement.getEventId()).thenReturn(UUID.randomUUID());
        when(evenement.getCommandeId()).thenReturn(UUID.randomUUID());
        when(evenement.getPayload()).thenReturn("{\"a\":1}");
        when(second.getEventId()).thenReturn(UUID.randomUUID());
        when(second.getCommandeId()).thenReturn(UUID.randomUUID());
        when(second.getPayload()).thenReturn("{\"b\":1}");
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.completedFuture(null));

        new OutboxPublisher(outbox, kafkaTemplate, "commande-events").publierEnAttente();

        InOrder ordre = inOrder(kafkaTemplate, evenement, second, outbox);
        ordre.verify(kafkaTemplate, times(2)).send(any(ProducerRecord.class));
        ordre.verify(evenement).setPublishedAt(any(Instant.class));
        ordre.verify(second).setPublishedAt(any(Instant.class));
        ordre.verify(outbox).saveAllAndFlush(List.of(evenement, second));
    }

    @Test
    void neMarqueQueLesEnvoisConfirmesSiUnEnvoiEchoue() {
        OutboxEventJpaEntity second = mock(OutboxEventJpaEntity.class);
        when(outbox.findTop100ByPublishedAtIsNullOrderByCreatedAtAsc())
                .thenReturn(List.of(evenement, second));
        when(evenement.getEventId()).thenReturn(UUID.randomUUID());
        when(evenement.getCommandeId()).thenReturn(UUID.randomUUID());
        when(evenement.getPayload()).thenReturn("{\"a\":1}");
        when(second.getEventId()).thenReturn(UUID.randomUUID());
        when(second.getCommandeId()).thenReturn(UUID.randomUUID());
        when(second.getPayload()).thenReturn("{\"b\":1}");
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.completedFuture(null))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("Kafka indisponible")));

        new OutboxPublisher(outbox, kafkaTemplate, "commande-events").publierEnAttente();

        verify(evenement).setPublishedAt(any(Instant.class));
        verify(second, never()).setPublishedAt(any(Instant.class));
        verify(outbox).saveAllAndFlush(List.of(evenement));
    }

    private void preparerEvenement() {
        when(outbox.findTop100ByPublishedAtIsNullOrderByCreatedAtAsc())
                .thenReturn(List.of(evenement));
        when(evenement.getEventId()).thenReturn(UUID.randomUUID());
        when(evenement.getCommandeId()).thenReturn(UUID.randomUUID());
        when(evenement.getPayload()).thenReturn("{\"test\":true}");
    }
}
