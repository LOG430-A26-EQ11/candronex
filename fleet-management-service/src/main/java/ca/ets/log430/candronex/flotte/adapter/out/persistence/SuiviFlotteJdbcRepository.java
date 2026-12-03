package ca.ets.log430.candronex.flotte.adapter.out.persistence;

import ca.ets.log430.candronex.commun.domaine.ClientId;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Repository
public class SuiviFlotteJdbcRepository {
    private final JdbcTemplate jdbc;

    public SuiviFlotteJdbcRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<LigneSuivi> lire(ClientId clientId, UUID flotteId, UUID ordreId) {
        return jdbc.query("""
                SELECT o.etat_ordre,
                       o.version_projection,
                       GREATEST(o.mis_a_jour_le, MAX(p.projete_le) OVER ()) AS mis_a_jour_le, o.total_elements,
                       s.drone_id, s.type_service, s.etat_configuration,
                       COALESCE(p.etat, s.etat_connectivite) AS etat_connectivite, s.erreur, o.accepted_at, s.configured_at, s.completed_at, p.session_id, p.observe_le, p.projete_le
                FROM suivi_ordre_flotte o
                LEFT JOIN suivi_service_drone s ON s.ordre_id = o.ordre_id
                LEFT JOIN suivi_session_pdu p ON p.empreinte_reseau = s.empreinte_reseau AND p.dnn = s.dnn
                    AND s.etat_configuration = 'CONFIGURED' AND p.debut >= s.configured_at
                WHERE o.client_id = ? AND o.flotte_id = ? AND o.ordre_id = ?
                ORDER BY s.drone_id, s.type_service
                """, (ligne, numero) -> new LigneSuivi(
                ligne.getString("etat_ordre"),
                ligne.getLong("version_projection"),
                ligne.getInt("total_elements"),
                ligne.getObject("mis_a_jour_le", OffsetDateTime.class).toInstant(),
                ligne.getString("drone_id"),
                ligne.getString("type_service"),
                ligne.getString("etat_configuration"),
                ligne.getString("etat_connectivite"),
                ligne.getString("erreur"),
                instant(ligne.getObject("accepted_at", OffsetDateTime.class)),
                instant(ligne.getObject("configured_at", OffsetDateTime.class)),
                instant(ligne.getObject("completed_at", OffsetDateTime.class)),
                ligne.getObject("session_id", UUID.class),
                instant(ligne.getObject("observe_le", OffsetDateTime.class)),
                instant(ligne.getObject("projete_le", OffsetDateTime.class))
        ), clientId.valeur(), flotteId, ordreId);
    }

    private static Instant instant(OffsetDateTime date) {
        return date == null ? null : date.toInstant();
    }

    public record LigneSuivi(
            String etatOrdre,
            long versionProjection,
            int totalElements,
            Instant misAJourLe,
            String droneId,
            String typeService,
            String etatConfiguration,
            String etatConnectivite,
            String erreur, Instant acceptedAt, Instant configuredAt, Instant completedAt, UUID sessionId, Instant connectiviteObserveeLe,
            Instant connectiviteProjeteeLe) {
        public LigneSuivi(String etatOrdre, long versionProjection, int totalElements, Instant misAJourLe,
                          String droneId, String typeService, String etatConfiguration, String etatConnectivite,
                          String erreur) {
            this(etatOrdre, versionProjection, totalElements, misAJourLe, droneId, typeService,
                    etatConfiguration, etatConnectivite, erreur, null, null, null, null, null, null);
        }
    }
}