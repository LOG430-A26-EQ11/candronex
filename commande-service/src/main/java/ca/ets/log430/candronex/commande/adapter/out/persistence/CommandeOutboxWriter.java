
package ca.ets.log430.candronex.commande.adapter.out.persistence;

import ca.ets.log430.candronex.commande.domain.Commande;
import ca.ets.log430.candronex.commun.ContexteTraceOutbox;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

@Component
public class CommandeOutboxWriter {

    private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();
    private final CommandeJpaRepository commandes;
    private final OutboxEventJpaRepository outbox;
    private final CommandeMapper mapper;
    private final EntityManager entityManager;

    public CommandeOutboxWriter(
            CommandeJpaRepository commandes,
            OutboxEventJpaRepository outbox,
            CommandeMapper mapper,
            EntityManager entityManager) {
        this.commandes = commandes;
        this.outbox = outbox;
        this.mapper = mapper;
        this.entityManager = entityManager;
    }

    @Transactional
    public void enregistrer(
            Commande commande,
            String eventType,
            String payload) {

        CommandeJpaEntity entite = commandes.saveAndFlush(mapper.versEntite(commande));
        entityManager.refresh(entite);

        if (entite.getCreeLe() == null) {
            throw new IllegalStateException("Date de création de la commande introuvable");
        }


        OutboxEventJpaEntity evenement =
                new OutboxEventJpaEntity(
                        commande.id().valeur(),
                        eventType,
                        payload
                );

        // 3. Enregistrer l'événement
        outbox.saveAndFlush(evenement);

    }

    private static java.util.UUID eventId(String payload) {
        try {
            var id = JSON.readTree(payload).path("eventId");
            return id.isTextual() ? java.util.UUID.fromString(id.asText()) : java.util.UUID.randomUUID();
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalArgumentException("JSON invalide", e); }
    }

    public record MessageOutbox(String eventType, String payload, String kafkaKey) {}

    @Transactional
    public void enregistrerParElement(
            Commande commande,
            Function<Instant, List<MessageOutbox>> construireMessages) {

        // 1. Enregistrer la commande et ses éléments
        CommandeJpaEntity entite = commandes.saveAndFlush(mapper.versEntite(commande));
        entityManager.refresh(entite);

        if (entite.getCreeLe() == null) {
            throw new IllegalStateException("Date d'acceptation introuvable");
        }

        // 2. Utiliser la date persistée dans PostgreSQL (UTC)
        Instant acceptedAt = entite.getAcceptedAt() != null
                ? entite.getAcceptedAt() : entite.getCreeLe().toInstant(ZoneOffset.UTC);
        List<MessageOutbox> messages = construireMessages.apply(acceptedAt);

        if (messages == null || messages.size() != commande.elements().size()) {
            throw new IllegalStateException("Un événement est requis par élément");
        }

        // 3. Enregistrer tous les événements dans la même transaction
        var evenements = new ArrayList<OutboxEventJpaEntity>();
        if (commande.flotteId() != null) {
            var id = commande.id().valeur();
            var eventId = UUID.randomUUID();
            var payload = JSON.createObjectNode();
            payload.put("eventId", eventId.toString());
            payload.put("eventType", "FleetConfigurationAccepted");
            payload.put("schemaVersion", 1);
            payload.put("occurredAt", acceptedAt.toString());
            payload.put("acceptedAt", acceptedAt.toString());
            payload.put("producer", "commande-service");
            payload.put("clientId", commande.clientId().valeur());
            payload.put("correlationId", id.toString());
            payload.putNull("causationId");
            payload.put("commandeId", id.toString());
            payload.put("flotteId", commande.flotteId().toString());
            payload.put("totalElements", messages.size());
            payload.put("revision", 0);
            ContexteTraceOutbox.enregistrer(payload);
            evenements.add(new OutboxEventJpaEntity(
                    id, "FleetConfigurationAccepted", payload.toString(), id.toString(), eventId));
        }
        evenements.addAll(messages.stream()
                .map(m -> new OutboxEventJpaEntity(
                        commande.id().valeur(),
                        m.eventType(),
                        m.payload(),
                        m.kafkaKey(), eventId(m.payload())
                ))
                .toList());

        outbox.saveAllAndFlush(evenements);
    }
}
