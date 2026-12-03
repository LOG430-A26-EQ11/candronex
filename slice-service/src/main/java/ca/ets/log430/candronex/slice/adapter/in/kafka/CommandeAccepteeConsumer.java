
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
    public void recevoir(String message) {

        try {
            CommandeAcceptee evenement =
                    json.readValue(message, CommandeAcceptee.class);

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

                activationService.traiterDepuisKafka(demande);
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
