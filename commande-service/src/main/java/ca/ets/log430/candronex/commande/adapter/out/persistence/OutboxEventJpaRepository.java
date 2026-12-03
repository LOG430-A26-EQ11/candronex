
package ca.ets.log430.candronex.commande.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

interface OutboxEventJpaRepository
        extends JpaRepository<OutboxEventJpaEntity, UUID> {

    @org.springframework.transaction.annotation.Transactional
    @org.springframework.data.jpa.repository.Query(value = """
            SELECT * FROM outbox_event WHERE published_at IS NULL
            ORDER BY created_at, event_id LIMIT 100 FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<OutboxEventJpaEntity>
    findTop100ByPublishedAtIsNullOrderByCreatedAtAsc();
    List<OutboxEventJpaEntity> findTop20ByPublishedAtIsNullOrderByCreatedAtAsc();
}