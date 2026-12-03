package ca.ets.log430.candronex.flotte.adapter.out.persistence;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.UUID;

@Repository
public class SessionsPduWriter {
    private final JdbcTemplate jdbc;

    public SessionsPduWriter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void enregistrer(UUID evenement, String imsi, String dnn, UUID session,
                            OffsetDateTime debut, OffsetDateTime observation, String etat) {
        if (jdbc.update("INSERT INTO inbox_connectivite VALUES (?) ON CONFLICT DO NOTHING", evenement) == 0) return;
        jdbc.update("""
                INSERT INTO suivi_session_pdu AS courante
                    (empreinte_reseau, dnn, session_id, debut, observe_le, etat, version)
                VALUES (encode(sha256(convert_to(?, 'UTF8')), 'hex'), ?, ?, ?, ?, ?, 1)
                ON CONFLICT (empreinte_reseau, dnn) DO UPDATE
                SET session_id=excluded.session_id, debut=excluded.debut, observe_le=excluded.observe_le,
                    etat=excluded.etat, projete_le=clock_timestamp(), version=courante.version+1
                WHERE excluded.debut > courante.debut
                   OR (excluded.session_id = courante.session_id AND excluded.debut = courante.debut
                       AND (excluded.observe_le > courante.observe_le
                            OR (excluded.observe_le = courante.observe_le AND excluded.etat='DISCONNECTED'))
                       AND courante.etat <> 'DISCONNECTED')
                """, imsi, dnn, session, debut, observation, etat);
    }
}
