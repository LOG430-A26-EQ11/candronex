package ca.ets.log430.candronex.flotte.adapter.out.persistence;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/** Projection matérialisée, sans jamais marquer un drone CONNECTED sans preuve réseau. */
@Repository
@EnableScheduling
public class ProjectionFlotteWriter {
    private final JdbcTemplate jdbc;

    public ProjectionFlotteWriter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void enregistrerElement(UUID commandeId, UUID flotteId, String clientId, int total,
                                    UUID elementId, String droneId, String typeService) {
        enregistrerElement(commandeId, flotteId, clientId, total, elementId, droneId, typeService, null);
    }

    @Transactional
    public void enregistrerElement(UUID commandeId, UUID flotteId, String clientId, int total,
                                    UUID elementId, String droneId, String typeService, Instant acceptedAt) {
        jdbc.update("""
                INSERT INTO suivi_ordre_flotte(ordre_id, client_id, flotte_id, etat_ordre, total_elements, accepted_at)
                SELECT ?, f.client_id, f.id, 'EN_COURS', ?, ?
                FROM flotte f WHERE f.id = ? AND f.client_id = ?
                ON CONFLICT (ordre_id) DO NOTHING
                """, commandeId, total, sqlDate(acceptedAt), flotteId, clientId);
        verrouillerOrdre(commandeId);
        // Ne pas projeter un ordre sur une flotte inexistante ou appartenant à un autre client.
        Integer valide = jdbc.queryForObject("""
                SELECT COUNT(*) FROM suivi_ordre_flotte
                WHERE ordre_id = ? AND flotte_id = ? AND client_id = ? AND total_elements = ?
                """, Integer.class, commandeId, flotteId, clientId, total);
        if (valide == null || valide != 1) {
            throw new IllegalStateException("Ordre de flotte inconnu ou contexte incohérent " + commandeId);
        }
        int ajoute = jdbc.update("""
                INSERT INTO suivi_service_drone
                    (ordre_id, element_id, drone_id, type_service, etat_configuration, etat_connectivite)
                VALUES (?, ?, ?, ?, 'PENDING', 'UNKNOWN')
                ON CONFLICT (ordre_id, drone_id, type_service) DO NOTHING
                """, commandeId, elementId, droneId, typeService);
        Integer association = jdbc.queryForObject("""
                SELECT COUNT(*) FROM suivi_service_drone
                WHERE ordre_id = ? AND element_id = ? AND drone_id = ? AND type_service = ?
                """, Integer.class, commandeId, elementId, droneId, typeService);
        if (association == null || association != 1) {
            throw new IllegalStateException("Conflit de projection d'élément pour " + commandeId);
        }
        int appliques = appliquerEnAttente(commandeId);
        if (ajoute > 0 || appliques > 0) recalculer(commandeId);
    }

    @Transactional
    public void enregistrerResultat(UUID eventId, UUID commandeId, UUID elementId,
                                    String clientId, String etatBrut, String erreur) {
        enregistrerResultat(eventId, commandeId, elementId, clientId, etatBrut, erreur, 0L);
    }

    @Transactional
    public void enregistrerResultat(UUID eventId, UUID commandeId, UUID elementId,
                                    String clientId, String etatBrut, String erreur, long revision) {
        enregistrerResultat(eventId, commandeId, elementId, clientId, etatBrut, erreur, revision, null, null, null, null);
    }

    @Transactional
    public void enregistrerResultat(UUID eventId, UUID commandeId, UUID elementId, String clientId,
                                    String etatBrut, String erreur, long revision,
                                    Instant configuredAt, Instant completedAt, String empreinte, String dnn) {
        verrouillerOrdre(commandeId);
        String etat = switch (etatBrut) {
            case "EN_ACTIVATION" -> "CONFIGURING";
            case "ACTIF" -> "CONFIGURED";
            case "ECHEC" -> "FAILED";
            case "ECHEC_INDETERMINE" -> "INDETERMINATE";
            case "ANNULE" -> "CANCELLED";
            case "COMPENSE" -> "COMPENSATED";
            case "ECHEC_COMPENSATION" -> "COMPENSATION_FAILED";
            default -> throw new IllegalArgumentException("État de configuration invalide: " + etatBrut);
        };
        int nouveau = jdbc.update("""
                INSERT INTO suivi_evenement_activation
                    (event_id, commande_id, element_id, client_id, etat_configuration, erreur, revision_resultat, configured_at, completed_at, empreinte_reseau, dnn)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (event_id) DO NOTHING
                """, eventId, commandeId, elementId, clientId, etat, erreur, revision, sqlDate(configuredAt), sqlDate(completedAt), empreinte, dnn);
        if (nouveau == 0) return;
        if (appliquerEnAttente(commandeId) > 0) recalculer(commandeId);
    }

    /** Rattrape aussi les messages arrivés simultanément sur deux topics différents. */
    @Scheduled(fixedDelayString = "${candronex.kafka.projection-retry-ms:2000}")
    @Transactional
    public void rattraperResultats() {
        var commandes = jdbc.queryForList("""
                SELECT DISTINCT i.commande_id FROM suivi_evenement_activation i
                JOIN suivi_ordre_flotte o ON o.ordre_id = i.commande_id AND o.client_id = i.client_id
                JOIN suivi_service_drone s ON s.ordre_id = o.ordre_id AND s.element_id = i.element_id
                WHERE i.applique = FALSE ORDER BY i.commande_id LIMIT 100
                """, UUID.class);
        for (UUID commandeId : commandes) {
            verrouillerOrdre(commandeId);
            if (appliquerEnAttente(commandeId) > 0) {
                recalculer(commandeId);
            }
        }
    }

    private void verrouillerOrdre(UUID commandeId) {
        jdbc.queryForList("SELECT ordre_id FROM suivi_ordre_flotte WHERE ordre_id=? FOR UPDATE", UUID.class, commandeId);
    }

    private int appliquerEnAttente(UUID commandeId) {
        var resultats = jdbc.query("""
                SELECT event_id, element_id, client_id, etat_configuration, erreur, revision_resultat, configured_at, completed_at, empreinte_reseau, dnn
                FROM suivi_evenement_activation
                WHERE commande_id = ? AND applique = FALSE
                ORDER BY recu_le, event_id
                """, (rs, row) -> new ResultatEnAttente(
                rs.getObject("event_id", UUID.class),
                rs.getObject("element_id", UUID.class),
                rs.getString("client_id"),
                rs.getString("etat_configuration"),
                rs.getString("erreur"), rs.getLong("revision_resultat"),
                rs.getObject("configured_at", OffsetDateTime.class),
                rs.getObject("completed_at", OffsetDateTime.class),
                rs.getString("empreinte_reseau"), rs.getString("dnn")), commandeId);
        int appliques = 0;
        for (ResultatEnAttente r : resultats) {
            int existe = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM suivi_service_drone s
                    JOIN suivi_ordre_flotte o ON o.ordre_id = s.ordre_id
                    WHERE s.ordre_id = ? AND s.element_id = ? AND o.client_id = ?
                    """, Integer.class, commandeId, r.elementId(), r.clientId());
            if (existe == 0) continue;  // Message en avance : sera rattrapé après l'ordre.
            int modifie = jdbc.update("""
                    UPDATE suivi_service_drone SET etat_configuration = ?, erreur = ?, revision_resultat = ?,
                        configured_at = ?, completed_at = ?, empreinte_reseau = ?, dnn = ?,
                        etat_connectivite = CASE WHEN ? IN ('CANCELLED','COMPENSATED','COMPENSATION_FAILED') THEN 'UNKNOWN' ELSE etat_connectivite END
                    WHERE ordre_id = ? AND element_id = ? AND revision_resultat < ?
                    """, r.etat(), r.erreur(), r.revision(), r.configuredAt(), r.completedAt(), r.empreinte(), r.dnn(), r.etat(), commandeId, r.elementId(), r.revision());
            jdbc.update("UPDATE suivi_evenement_activation SET applique = TRUE WHERE event_id = ?", r.eventId());
            appliques += modifie;
        }
        return appliques;
    }

    private void recalculer(UUID commandeId) {
        jdbc.update("""
                UPDATE suivi_ordre_flotte o SET
                    etat_ordre = CASE
                        WHEN (SELECT COUNT(*) FROM suivi_service_drone s WHERE s.ordre_id = o.ordre_id)
                                < o.total_elements THEN 'EN_COURS'
                        WHEN EXISTS (SELECT 1 FROM suivi_service_drone s
                                     WHERE s.ordre_id = o.ordre_id
                                       AND s.etat_configuration IN ('PENDING','CONFIGURING')) THEN 'EN_COURS'
                        WHEN EXISTS (SELECT 1 FROM suivi_service_drone s
                                     WHERE s.ordre_id = o.ordre_id
                                       AND s.etat_configuration IN ('FAILED','INDETERMINATE','COMPENSATION_FAILED')) THEN 'TERMINEE_AVEC_ERREURS'
                        WHEN NOT EXISTS (SELECT 1 FROM suivi_service_drone s WHERE s.ordre_id=o.ordre_id
                                         AND s.etat_configuration NOT IN ('CANCELLED','COMPENSATED')) THEN 'ANNULEE'
                        WHEN EXISTS (SELECT 1 FROM suivi_service_drone s WHERE s.ordre_id=o.ordre_id
                                     AND s.etat_configuration IN ('CANCELLED','COMPENSATED')) THEN 'TERMINEE_AVEC_ERREURS'
                        ELSE 'CONFIGUREE'
                    END,
                    version_projection = o.version_projection + 1,
                    mis_a_jour_le = CURRENT_TIMESTAMP
                WHERE o.ordre_id = ?
                """, commandeId);
    }

    private static OffsetDateTime sqlDate(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    private record ResultatEnAttente(UUID eventId, UUID elementId, String clientId,
                                     String etat, String erreur, long revision, OffsetDateTime configuredAt, OffsetDateTime completedAt, String empreinte, String dnn) {}
}
