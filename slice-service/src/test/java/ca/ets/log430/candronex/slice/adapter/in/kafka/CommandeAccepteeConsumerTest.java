
package ca.ets.log430.candronex.slice.adapter.in.kafka;

import ca.ets.log430.candronex.slice.application.ActivationService;
import ca.ets.log430.candronex.slice.application.DemanderActivationCommand;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(MockitoExtension.class)
class CommandeAccepteeConsumerTest {

    @Mock
    private ActivationService activationService;

    @Test
    void ignoreLesNotificationsAgregeesDeFlotte() {
        var consumer = new CommandeAccepteeConsumer(activationService, new ObjectMapper());
        consumer.recevoir("""
                {"eventType":"FleetConfigurationAccepted","totalElements":4}
                """);
        consumer.recevoir("""
                {"eventType":"FleetConfigurationProgressed","processedElements":2,"totalElements":4}
                """);
        verifyNoInteractions(activationService);
    }

    @Test
    void transformeEvenementKafkaEnDemandeActivation() {

        ObjectMapper json = new ObjectMapper()
                .registerModule(new JavaTimeModule());

        var consumer = new CommandeAccepteeConsumer(
                activationService, json
        );

        String message = """
                {
                  "commandeId": "11111111-1111-1111-1111-111111111111",
                  "clientId": "CLIENT-TEST",
                  "acceptedAt": "2026-12-01T20:00:00Z",
                  "elements": [
                    {
                      "elementId": "22222222-2222-2222-2222-222222222222",
                      "droneId": "DRN-001",
                      "typeService": "C2",
                      "caracteristiques": {
                        "sst": 2,
                        "sd": "000001",
                        "dnn": "c2",
                        "fiveQi": 7,
                        "arp": 2,
                        "ambrMontant": "20 Mbps",
                        "ambrDescendant": "20 Mbps"
                      }
                    }
                  ]
                }
                """;

        consumer.recevoir(message);

        ArgumentCaptor<DemanderActivationCommand> captor =
                ArgumentCaptor.forClass(DemanderActivationCommand.class);

        verify(activationService, times(1))
                .traiterDepuisKafka(captor.capture());

        DemanderActivationCommand demande = captor.getValue();

        assertThat(demande.clientId()).isEqualTo("CLIENT-TEST");
        assertThat(demande.droneId()).isEqualTo("DRN-001");
        assertThat(demande.typeService()).isEqualTo("C2");
        assertThat(demande.fiveQi()).isEqualTo(7);
        assertThat(demande.acceptedAt())
                .isEqualTo(Instant.parse("2026-12-01T20:00:00Z"));
        assertThat(demande.commandeId())
                .isEqualTo(UUID.fromString(
                        "11111111-1111-1111-1111-111111111111"
                ));
    }


    @Test
    void traiteDeuxElementsDuMemeEvenement() throws Exception {

        ObjectMapper json = new ObjectMapper()
                .registerModule(new JavaTimeModule());

        var consumer = new CommandeAccepteeConsumer(
                activationService, json
        );

        String message = """
            {
              "commandeId": "11111111-1111-1111-1111-111111111111",
              "clientId": "CLIENT-TEST",
              "acceptedAt": "2026-12-01T20:00:00Z",
              "elements": [
                {
                  "elementId": "22222222-2222-2222-2222-222222222222",
                  "droneId": "DRN-001",
                  "typeService": "C2",
                  "caracteristiques": {
                    "sst": 2, "sd": "000001", "dnn": "c2",
                    "fiveQi": 7, "arp": 2,
                    "ambrMontant": "20 Mbps",
                    "ambrDescendant": "20 Mbps"
                  }
                },
                {
                  "elementId": "33333333-3333-3333-3333-333333333333",
                  "droneId": "DRN-002",
                  "typeService": "IMAGING",
                  "caracteristiques": {
                    "sst": 2, "sd": "000002", "dnn": "imaging",
                    "fiveQi": 8, "arp": 2,
                    "ambrMontant": "30 Mbps",
                    "ambrDescendant": "30 Mbps"
                  }
                }
              ]
            }
            """;

        consumer.recevoir(message);

        ArgumentCaptor<DemanderActivationCommand> captor =
                ArgumentCaptor.forClass(DemanderActivationCommand.class);

        verify(activationService, times(2))
                .traiterDepuisKafka(captor.capture());

        assertThat(captor.getAllValues())
                .extracting(DemanderActivationCommand::droneId)
                .containsExactly("DRN-001", "DRN-002");
    }


    @Test
    void rejetteUnEvenementJsonInvalide() {

        ObjectMapper json = new ObjectMapper()
                .registerModule(new JavaTimeModule());

        var consumer = new CommandeAccepteeConsumer(
                activationService, json
        );

        // Message JSON volontairement invalide
        String message = "{ ceci n'est pas du JSON valide }";

        assertThatThrownBy(() -> consumer.recevoir(message))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("CommandeAcceptee invalide");

        // Aucune activation ne doit être demandée
        verifyNoInteractions(activationService);
    }


    @Test
    void propageUneErreurTechniqueActivation() {

        ObjectMapper json = new ObjectMapper()
                .registerModule(new JavaTimeModule());

        var consumer = new CommandeAccepteeConsumer(
                activationService, json
        );

        String message = """
            {
              "commandeId": "11111111-1111-1111-1111-111111111111",
              "clientId": "CLIENT-TEST",
              "acceptedAt": "2026-12-01T20:00:00Z",
              "elements": [
                {
                  "elementId": "22222222-2222-2222-2222-222222222222",
                  "droneId": "DRN-001",
                  "typeService": "C2",
                  "caracteristiques": {
                    "sst": 2,
                    "sd": "000001",
                    "dnn": "c2",
                    "fiveQi": 7,
                    "arp": 2,
                    "ambrMontant": "20 Mbps",
                    "ambrDescendant": "20 Mbps"
                  }
                }
              ]
            }
            """;

        // Simulation d'une panne technique
        doThrow(new IllegalStateException("Base indisponible")).when(activationService).traiterDepuisKafka(any());

        // Le Consumer ne doit pas masquer la panne
        assertThatThrownBy(() -> consumer.recevoir(message))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Base indisponible");

        verify(activationService, times(1))
                .traiterDepuisKafka(any());
    }



}
