
package ca.ets.log430.candronex.commande.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

interface OutboxEventJpaRepository
        extends JpaRepository<OutboxEventJpaEntity, UUID> {

    List<OutboxEventJpaEntity>
    findTop100ByPublishedAtIsNullOrderByCreatedAtAsc();
    List<OutboxEventJpaEntity> findTop20ByPublishedAtIsNullOrderByCreatedAtAsc();
}