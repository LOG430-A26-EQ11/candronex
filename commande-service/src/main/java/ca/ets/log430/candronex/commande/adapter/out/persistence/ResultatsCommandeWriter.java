package ca.ets.log430.candronex.commande.adapter.out.persistence;

import ca.ets.log430.candronex.commun.ContexteTraceOutbox;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.UUID;

/** Met à jour les éléments et publie la fin de flotte dans la même transaction. */
@Repository
public class ResultatsCommandeWriter {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final OutboxEventJpaRepository outbox;
    public ResultatsCommandeWriter(JdbcTemplate jdbc, ObjectMapper json, OutboxEventJpaRepository outbox) {
        this.jdbc = jdbc; this.json = json; this.outbox = outbox;
    }
    @Transactional
    public void enregistrer(JsonNode event) {
        UUID id = UUID.fromString(event.path("commandeId").asText());
        UUID element = UUID.fromString(event.path("elementId").asText());
        UUID eventId = UUID.fromString(event.path("eventId").asText());
        String client = event.path("clientId").asText();
        if (jdbc.queryForList("SELECT id FROM commande WHERE id=? AND client_id=? FOR UPDATE", UUID.class, id, client).isEmpty()) return;
        if (jdbc.update("INSERT INTO inbox_resultat_commande(event_id) VALUES (?) ON CONFLICT DO NOTHING", eventId) == 0) return;
        String brut = event.path("etatConfiguration").asText();
        String etat = switch (brut) {
            case "ACTIF" -> "ACTIF";
            case "ECHEC", "ECHEC_INDETERMINE", "ECHEC_COMPENSATION" -> "ECHEC";
            case "ANNULE" -> "ANNULE";
            case "COMPENSE" -> "COMPENSE";
            case "EN_ACTIVATION" -> "EN_COURS";
            default -> throw new IllegalArgumentException("Résultat inconnu: " + brut);
        };
        long revision = event.path("revision").asLong(0L);
        int modifie = jdbc.update("UPDATE element_commande SET etat=?, etat_resultat=?, revision_resultat=? WHERE commande_id=? AND id=? AND revision_resultat < ?",
                etat, brut, revision, id, element, revision);
        int acquittements = 0;
        if (event.hasNonNull("causationId")) {
            UUID cause = UUID.fromString(event.get("causationId").asText());
            if (!"EN_ACTIVATION".equals(brut)) {
                acquittements = jdbc.update("DELETE FROM attente_cycle_vie WHERE event_id=? AND commande_id=?", cause, id);
            }
        }
        if (modifie == 0 && acquittements == 0) return;
        if (Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM attente_cycle_vie WHERE commande_id=?)", Boolean.class, id))) return;
        UUID flotte = jdbc.queryForObject("SELECT flotte_id FROM commande WHERE id=?", UUID.class, id);
        if (flotte == null) return;
        var etats = jdbc.query("SELECT id, etat, revision_resultat FROM element_commande WHERE commande_id=? ORDER BY id",
                (rs, n) -> new Element(rs.getObject("id", UUID.class), rs.getString("etat"), rs.getLong("revision_resultat")), id);
        if (etats.isEmpty() || etats.stream().anyMatch(e -> e.etat.equals("RECU") || e.etat.equals("EN_COURS"))) return;
        String signature = etats.toString();
        int change = jdbc.update("""
                INSERT INTO resultat_ordre_flotte(commande_id, signature_resultat) VALUES (?, ?)
                ON CONFLICT (commande_id) DO UPDATE SET signature_resultat=EXCLUDED.signature_resultat
                WHERE resultat_ordre_flotte.signature_resultat<>EXCLUDED.signature_resultat
                """, id, signature);
        if (change == 0) return;
        long actifs = etats.stream().filter(e -> e.etat.equals("ACTIF")).count();
        long retires = etats.stream().filter(e -> e.etat.equals("ANNULE") || e.etat.equals("COMPENSE")).count();
        String type = actifs == etats.size() ? "FleetConfigurationCompleted" : retires == etats.size() ? "FleetConfigurationCancelled" : "FleetConfigurationPartiallyCompleted";
        UUID finId = UUID.randomUUID();
        var payload = json.createObjectNode();
        payload.put("eventId", finId.toString()); payload.put("eventType", type); payload.put("schemaVersion", 1);
        payload.put("occurredAt", Instant.now().toString()); payload.put("producer", "commande-service");
        payload.put("clientId", client); payload.put("correlationId", id.toString()); payload.put("causationId", eventId.toString());
        payload.set("traceId", event.path("traceId").isTextual() ? event.path("traceId") : json.nullNode());
        payload.put("commandeId", id.toString()); payload.put("flotteId", flotte.toString());
        payload.put("totalElements", etats.size()); payload.put("configured", actifs); payload.put("cancelledOrCompensated", retires);
        payload.put("failed", etats.size() - actifs - retires);
        ContexteTraceOutbox.enregistrer(payload);
        outbox.saveAndFlush(new OutboxEventJpaEntity(id, type, payload.toString(), id.toString(), finId));
    }
    private record Element(UUID id, String etat, long revision) {}
}
