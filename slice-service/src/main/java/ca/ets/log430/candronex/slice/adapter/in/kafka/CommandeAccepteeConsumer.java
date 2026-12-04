
package ca.ets.log430.candronex.slice.adapter.in.kafka;

import ca.ets.log430.candronex.slice.application.ActivationService;
import ca.ets.log430.candronex.slice.application.DemanderActivationCommand;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Component
@ConditionalOnProperty(
        prefix = "candronex.kafka",
        name = "consumer-enabled",
        havingValue = "true"
)
public class CommandeAccepteeConsumer {

    private static final Logger log =
            LoggerFactory.getLogger(CommandeAccepteeConsumer.class);

    private final ActivationService activationService;
    private final ObjectMapper json;
    @org.springframework.beans.factory.annotation.Autowired
    private ca.ets.log430.candronex.slice.application.CycleVieActivationService cycle;


    public CommandeAccepteeConsumer(
            ActivationService activationService,
            ObjectMapper json) {
        this.activationService = activationService;
        this.json = json;
    }

    @KafkaListener(
            topics = "${candronex.kafka.topic}",
            containerFactory = "commandeKafkaListenerContainerFactory"
    )
    public void recevoirKafka(String message, @org.springframework.messaging.handler.annotation.Header(name="eventId", required=false) byte[] entete) {
        UUID eventId = entete == null ? null : UUID.fromString(new String(entete, java.nio.charset.StandardCharsets.UTF_8));
        recevoirInterne(message, eventId);
    }

    public void recevoir(String message) { recevoirInterne(message, null); }

    private void recevoirInterne(String message, UUID eventId) {

        try {
            var arbre = json.readTree(message);
            String action = arbre.path("eventType").asText("");
            if (java.util.Set.of("FleetConfigurationAccepted", "FleetConfigurationProgressed",
                    "FleetConfigurationCompleted", "FleetConfigurationPartiallyCompleted",
                    "FleetConfigurationCancelled").contains(action)) return;
            if (!action.isEmpty() && !action.equals("CommandeAcceptee") && !action.equals("RepriseConfigurationDemandee")
                    && !action.equals("AnnulationConfigurationDemandee")) throw new IllegalArgumentException("Type d'événement inconnu " + action);
            UUID identifiant = arbre.hasNonNull("eventId") ? UUID.fromString(arbre.path("eventId").asText()) : eventId;
            String traceId = arbre.path("traceId").asText("");
            if (traceId.matches("[0-9a-f]{32}")) MDC.put("traceId", traceId);
            if (identifiant != null) MDC.put("causationId", identifiant.toString());
            // Les nouveaux événements contiennent des métadonnées d'enveloppe supplémentaires.
            CommandeAcceptee evenement =
                    json.readerFor(CommandeAcceptee.class).without(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).readValue(message);

            log.info("Commande Kafka reçue : {}",
                    evenement.commandeId());

            for (Element element : evenement.elements()) {
                Caracteristiques c = element.caracteristiques();

                var demande = new DemanderActivationCommand(
                        evenement.clientId(),
                        evenement.commandeId(),
                        element.elementId(),
                        element.droneId(),
                        element.typeService(),
                        evenement.acceptedAt(),
                        c.sst(),
                        c.sd(),
                        c.dnn(),
                        c.fiveQi(),
                        c.arp(),
                        c.ambrMontant(),
                        c.ambrDescendant()
                );

                if (action.equals("RepriseConfigurationDemandee") || action.equals("AnnulationConfigurationDemandee")) {
                    if (identifiant == null) throw new IllegalArgumentException("eventId obligatoire");
                    cycle.traiter(identifiant, action, demande);
                } else if (identifiant == null || !cycle.dejaTraite(identifiant, element.elementId())) {
                    activationService.traiterDepuisKafka(demande);
                    if (identifiant != null) cycle.memoriser(identifiant, element.elementId());
                }
                log.info(
                        "Traitement Kafka terminé : elementId={}",
                        element.elementId()
                );
            }

        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(
                    "Événement CommandeAcceptee invalide", e
            );
        } finally {
            MDC.remove("commandeId");
            MDC.remove("traceId");
            MDC.remove("causationId");
        }
    }

    public record CommandeAcceptee(
            UUID commandeId,
            String clientId,
            Instant acceptedAt,
            List<Element> elements,
            UUID flotteId,
            Integer totalElements) {}

    public record Element(
            UUID elementId,
            String droneId,
            String typeService,
            Caracteristiques caracteristiques) {}

    public record Caracteristiques(
            int sst,
            String sd,
            String dnn,
            int fiveQi,
            int arp,
            String ambrMontant,
            String ambrDescendant) {}
}
