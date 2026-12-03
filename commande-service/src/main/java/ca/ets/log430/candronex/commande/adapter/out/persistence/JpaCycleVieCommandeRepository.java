package ca.ets.log430.candronex.commande.adapter.out.persistence;

import ca.ets.log430.candronex.commun.ContexteTraceOutbox;
import ca.ets.log430.candronex.commande.adapter.out.event.CommandeAccepteePayload;
import ca.ets.log430.candronex.commande.domain.*;
import ca.ets.log430.candronex.commun.domaine.DonneeInvalideException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

@Repository
public class JpaCycleVieCommandeRepository implements CycleVieCommandePort {
    private final CommandeJpaRepository commandes;
    private final CommandeMapper mapper;
    private final OutboxEventJpaRepository outbox;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final boolean cleParService;
    public JpaCycleVieCommandeRepository(CommandeJpaRepository commandes, CommandeMapper mapper,
            OutboxEventJpaRepository outbox, JdbcTemplate jdbc, ObjectMapper json,
            @Value("${CANDRONEX_KAFKA_KEY_PAR_SERVICE:false}") boolean cleParService) {
        this.commandes = commandes; this.mapper = mapper; this.outbox = outbox;
        this.jdbc = jdbc; this.json = json; this.cleParService = cleParService;
    }
    @Override @Transactional
    public Acceptation soumettre(Demande d) {
        if (jdbc.queryForList("SELECT id FROM commande WHERE id=? AND client_id=? FOR UPDATE", UUID.class, d.commandeId(), d.clientId()).isEmpty())
            throw new CommandeIntrouvableException(new CommandeId(d.commandeId()));
        var entite = commandes.findByIdAndClientId(d.commandeId(), d.clientId())
                .orElseThrow(() -> new CommandeIntrouvableException(new CommandeId(d.commandeId())));
        var base = CommandeAccepteePayload.depuis(mapper.versDomaine(entite), entite.getCreeLe().toInstant(ZoneOffset.UTC));
        var selection = base.elements().stream().filter(e -> d.elements().isEmpty() || d.elements().contains(e.elementId())).toList();
        if (selection.isEmpty() || (!d.elements().isEmpty() && selection.size() != d.elements().size()))
            throw new DonneeInvalideException("ELEMENT_INCONNU", "Un élément ne fait pas partie de la commande.");
        var eligibles = "REPRISE".equals(d.action())
                ? new java.util.HashSet<>(jdbc.queryForList("""
                        SELECT id FROM element_commande WHERE commande_id = ?
                        AND etat_resultat IN ('ECHEC', 'ECHEC_INDETERMINE')
                        """, UUID.class, d.commandeId()))
                : null;
        var cibles = selection.stream().filter(e -> eligibles == null || eligibles.contains(e.elementId())).toList();
        String contenu = d.action() + "|" + d.elements() + "|" + (d.motif() == null ? "" : d.motif());
        UUID demandeId = UUID.randomUUID();
        int insere = jdbc.update("""
                INSERT INTO demande_cycle_vie (id, commande_id, cle, contenu, nb_elements)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT (commande_id, cle) DO NOTHING
                """, demandeId, d.commandeId(), d.cle(), contenu, cibles.size());
        if (insere == 0) {
            return jdbc.queryForObject("SELECT id, contenu, nb_elements FROM demande_cycle_vie WHERE commande_id=? AND cle=?",
                    (rs, n) -> {
                        if (!contenu.equals(rs.getString("contenu"))) throw new CleIdempotenceReutiliseeException();
                        return new Acceptation(rs.getObject("id", UUID.class), rs.getInt("nb_elements"), false);
                    }, d.commandeId(), d.cle());
        }
        if (d.action().equals("ANNULATION")) {
            int enCours = jdbc.queryForObject("SELECT COUNT(*) FROM element_commande WHERE commande_id=? AND (etat IN ('RECU','EN_COURS') OR etat_resultat='ECHEC_COMPENSATION')", Integer.class, d.commandeId());
            if (enCours == 0) throw new DonneeInvalideException("ANNULATION_IMPOSSIBLE", "Ordre déjà terminé : annulation non autorisée.");
        }
        // L'inventaire Slice décidera, à réception, quels éléments sont encore éligibles.
        String type = d.action().equals("REPRISE") ? "RepriseConfigurationDemandee" : "AnnulationConfigurationDemandee";
        outbox.saveAllAndFlush(cibles.stream().map(element -> {
            var payload = json.createObjectNode();
            UUID eventId = UUID.nameUUIDFromBytes((demandeId + ":" + element.elementId())
                    .getBytes(StandardCharsets.UTF_8));
            jdbc.update("INSERT INTO attente_cycle_vie(event_id, commande_id) VALUES (?, ?)", eventId, d.commandeId());
            payload.put("eventId", eventId.toString());
            payload.put("eventType", type);
            payload.put("schemaVersion", 1);
            payload.put("traceId", org.slf4j.MDC.get("traceId"));
            payload.put("occurredAt", java.time.Instant.now().toString());
            payload.put("producer", "commande-service");
            payload.put("correlationId", d.commandeId().toString());
            payload.put("causationId", demandeId.toString());
            payload.put("commandeId", d.commandeId().toString());
            payload.put("clientId", d.clientId());
            payload.put("acceptedAt", base.acceptedAt().toString());
            payload.put("motif", d.motif());
            ContexteTraceOutbox.enregistrer(payload);
            payload.set("elements", json.valueToTree(List.of(element)));
            String cle = cleParService ? UUID.nameUUIDFromBytes((element.droneId() + "|" + element.typeService())
                    .getBytes(StandardCharsets.UTF_8)).toString() : element.droneId();
            return new OutboxEventJpaEntity(d.commandeId(), type, payload.toString(), cle, eventId);
        }).toList());
        return new Acceptation(demandeId, cibles.size(), true);
    }
}
