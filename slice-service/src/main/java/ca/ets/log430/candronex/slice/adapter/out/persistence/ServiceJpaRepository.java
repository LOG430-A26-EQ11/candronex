package ca.ets.log430.candronex.slice.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

interface ServiceJpaRepository extends JpaRepository<ServiceJpaEntity, UUID> {
    Optional<ServiceJpaEntity> findByCommandeIdAndElementId(UUID commandeId, UUID elementId);
    Optional<ServiceJpaEntity> findByIdAndClientId(UUID id, String clientId);
    List<ServiceJpaEntity> findByClientIdAndCommandeIdOrderByAcceptedAtAsc(String clientId, UUID commandeId);
    List<ServiceJpaEntity> findByEtatIn(List<String> etats);
    @Modifying
    @Transactional
    @Query(value = """
    UPDATE service
    SET etat = 'EN_ACTIVATION',
        activation_started_at = CURRENT_TIMESTAMP, tentative = tentative + 1
    WHERE id = :id
      AND etat = 'EN_ATTENTE'
    """, nativeQuery = true)
    int prendreEnChargeSiEnAttente(@Param("id") UUID id);
}
