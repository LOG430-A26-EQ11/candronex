package ca.ets.log430.candronex.commande.adapter.out.persistence;

import ca.ets.log430.candronex.commun.ContexteTraceOutbox;
import ca.ets.log430.candronex.commande.domain.*;
import ca.ets.log430.candronex.commun.domaine.ClientId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import ca.ets.log430.candronex.commande.adapter.out.event.CommandeAccepteePayload;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.util.Optional;
import java.util.UUID;

/**
 * Adaptateur de sortie : la commande et ses éléments sont enregistrés
 * dans UNE seule transaction (tout ou rien).
 */
@Repository
public class JpaCommandeRepository implements CommandeRepository {
    private static final Logger log = LoggerFactory.getLogger(JpaCommandeRepository.class);
    private static final ObjectMapper JSON =
            new ObjectMapper()
                    .registerModule(new JavaTimeModule())
                    .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private final CommandeJpaRepository jpa;
    private final CommandeMapper mapper;
    private final CommandeOutboxWriter outboxWriter;

    @Value("${candronex.activation.mode:REST}")
    private String modeActivation = "REST";

    /** Activation opt-in: partition par couple (drone, type de service).
     *  Valeur false par defaut pour preserver les contraintes de l'equipe. */
    @Value("${CANDRONEX_KAFKA_KEY_PAR_SERVICE:false}")
    private boolean kafkaKeyParService = false;

    JpaCommandeRepository(CommandeJpaRepository jpa, CommandeMapper mapper, CommandeOutboxWriter outboxWriter) {
        this.jpa = jpa;
        this.mapper = mapper;
        this.outboxWriter = outboxWriter;
    }

    /**
     * La contrainte UNIQUE (client_id, cle_idempotence) tranche entre deux requêtes simultanées.
     * Volontairement SANS @Transactional : saveAndFlush s'exécute dans sa propre transaction,
     * ce qui permet de relire la commande gagnante après l'échec.
     */
    @Override
    public Commande enregistrerSiAbsent(Commande commande) {
        return enregistrerSiAbsent(commande, commande.flotteId());
    }

    @Override
    public Commande enregistrerSiAbsent(Commande commande, UUID flotteId) {
        try {
            if ("KAFKA".equalsIgnoreCase(modeActivation)) {
                outboxWriter.enregistrerParElement(commande, acceptedAt -> {
                    var base = CommandeAccepteePayload.depuis(commande, acceptedAt);

                    return base.elements().stream().map(element -> {
                        var evenement = new CommandeAccepteePayload(
                                base.commandeId(),
                                base.clientId(),
                                acceptedAt,
                                java.util.List.of(element),
                                flotteId,
                                base.totalElements()
                        );

                        try {
                            return new CommandeOutboxWriter.MessageOutbox(
                                    "CommandeAcceptee",
                                    enveloppe(evenement),
                                    kafkaKeyParService
                                            ? UUID.nameUUIDFromBytes(
                                                    (element.droneId() + "|" + element.typeService())
                                                            .getBytes(java.nio.charset.StandardCharsets.UTF_8)
                                            ).toString()
                                            : element.droneId()
                            );
                        } catch (JsonProcessingException e) {
                            throw new IllegalStateException("Erreur JSON pour " + element.elementId(), e);
                        }
                    }).toList();
                });
            } else if ("REST".equalsIgnoreCase(modeActivation)) {

                // Version A
                jpa.saveAndFlush(mapper.versEntite(commande));

            } else {
                throw new IllegalStateException(
                        "Mode d'activation inconnu : " + modeActivation
                );
            }

            log.info(
                    "Commande enregistrée : {} (mode={})",
                    commande.id().valeur(),
                    modeActivation
            );

            return commande;

        } catch (DataIntegrityViolationException e) {
            return trouverParCle(
                    commande.clientId(),
                    commande.cleIdempotence()
            ).orElseThrow(() -> e);
        }
    }

    private static String enveloppe(CommandeAccepteePayload e) throws JsonProcessingException {
        com.fasterxml.jackson.databind.node.ObjectNode json = JSON.valueToTree(e);
        json.put("eventId", UUID.randomUUID().toString());
        json.put("eventType", "CommandeAcceptee");
        json.put("schemaVersion", 1);
        json.put("traceId", org.slf4j.MDC.get("traceId"));
        json.put("occurredAt", e.acceptedAt().toString());
        json.put("producer", "commande-service");
        json.put("correlationId", e.commandeId().toString());
        ContexteTraceOutbox.enregistrer(json);
        return JSON.writeValueAsString(json);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Commande> trouver(ClientId clientId, CommandeId commandeId) {
        return jpa.findByIdAndClientId(commandeId.valeur(), clientId.valeur()).map(mapper::versDomaine);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Commande> trouverParCle(ClientId clientId, CleIdempotence cle) {
        return jpa.findByClientIdAndCleIdempotence(clientId.valeur(), cle.valeur()).map(mapper::versDomaine);
    }
}
