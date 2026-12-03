
package ca.ets.log430.candronex.commande.adapter.out.persistence;

import ca.ets.log430.candronex.commande.domain.Commande;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.Function;

@Component
public class CommandeOutboxWriter {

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
        Instant acceptedAt = entite.getCreeLe().toInstant(ZoneOffset.UTC);
        List<MessageOutbox> messages = construireMessages.apply(acceptedAt);

        if (messages == null || messages.size() != commande.elements().size()) {
            throw new IllegalStateException("Un événement est requis par élément");
        }

        // 3. Enregistrer tous les événements dans la même transaction
        var evenements = messages.stream()
                .map(m -> new OutboxEventJpaEntity(
                        commande.id().valeur(),
                        m.eventType(),
                        m.payload(),
                        m.kafkaKey()
                ))
                .toList();

        outbox.saveAllAndFlush(evenements);
    }
}
