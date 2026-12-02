
package ca.ets.log430.candronex.commande.adapter.out.persistence;

import ca.ets.log430.candronex.commande.domain.Commande;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class CommandeOutboxWriter {

    private final CommandeJpaRepository commandes;
    private final OutboxEventJpaRepository outbox;
    private final CommandeMapper mapper;

    public CommandeOutboxWriter(
            CommandeJpaRepository commandes,
            OutboxEventJpaRepository outbox,
            CommandeMapper mapper) {

        this.commandes = commandes;
        this.outbox = outbox;
        this.mapper = mapper;
    }

    @Transactional
    public void enregistrer(
            Commande commande,
            String eventType,
            String payload) {

        // 1. Enregistrer la commande et ses éléments
        commandes.saveAndFlush(mapper.versEntite(commande));

        // 2. Créer l'événement Outbox
        OutboxEventJpaEntity evenement =
                new OutboxEventJpaEntity(
                        commande.id().valeur(),
                        eventType,
                        payload
                );

        // 3. Enregistrer l'événement
        outbox.saveAndFlush(evenement);
    }
}
