package ca.ets.log430.candronex.commande.adapter.out.persistence;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "outbox_event")
public class OutboxEventJpaEntity {

    @Id
    @Column(name = "event_id")
    private UUID eventId;

    @Column(name = "commande_id", nullable = false)
    private UUID commandeId;

    @Column(name = "kafka_key", length = 128)
    private String kafkaKey;

    @Column(name = "event_type", nullable = false)
    private String eventType;

    @Column(name = "payload", nullable = false, columnDefinition = "TEXT")
    private String payload;

    @Column(name = "created_at", insertable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "published_at")
    private Instant publishedAt;

    protected OutboxEventJpaEntity() {
    }

    public OutboxEventJpaEntity(UUID commandeId, String eventType, String payload) {
        this(commandeId, eventType, payload, null);
    }

    public OutboxEventJpaEntity(UUID commandeId, String eventType, String payload, String kafkaKey) {
        this(commandeId, eventType, payload, kafkaKey, UUID.randomUUID());
    }

    public OutboxEventJpaEntity(UUID commandeId, String eventType, String payload, String kafkaKey, UUID eventId) {
        this.eventId = eventId;
        this.commandeId = commandeId;
        this.eventType = eventType;
        this.payload = payload;
        this.kafkaKey = kafkaKey;
    }

    public UUID getEventId() {
        return eventId;
    }

    public String getPayload() {
        return payload;
    }

    public UUID getCommandeId() {
        return commandeId;
    }

    public String getKafkaKey() {
        return kafkaKey;
    }

    public void setPublishedAt(Instant publishedAt) {
        this.publishedAt = publishedAt;
    }

}
