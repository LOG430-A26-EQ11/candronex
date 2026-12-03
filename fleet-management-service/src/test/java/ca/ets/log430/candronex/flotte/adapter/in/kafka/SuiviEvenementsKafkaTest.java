package ca.ets.log430.candronex.flotte.adapter.in.kafka;

import ca.ets.log430.candronex.flotte.adapter.out.persistence.ProjectionFlotteWriter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.*;

class SuiviEvenementsKafkaTest {
    private final ProjectionFlotteWriter projection = mock(ProjectionFlotteWriter.class);
    private final SuiviEvenementsKafka consumer = new SuiviEvenementsKafka(projection, new ObjectMapper());

    @Test
    void commandeIndividuelleNestPasUnOrdreDeFlotte() throws Exception {
        consumer.commandeAcceptee("""
            {"commandeId":"11111111-1111-1111-1111-111111111111",
             "clientId":"inspectra-demo", "elements":[]}
            """);
        verifyNoInteractions(projection);
    }

    @Test
    void commandeDeFlotteDeclareSonElement() throws Exception {
        consumer.commandeAcceptee("""
            {"commandeId":"11111111-1111-1111-1111-111111111111",
             "flotteId":"33333333-3333-3333-3333-333333333333",
             "clientId":"inspectra-demo", "totalElements":2,
             "elements":[{"elementId":"22222222-2222-2222-2222-222222222222",
                          "droneId":"DRONE-600", "typeService":"C2"}]}
            """);
        verify(projection).enregistrerElement(
                java.util.UUID.fromString("11111111-1111-1111-1111-111111111111"),
                java.util.UUID.fromString("33333333-3333-3333-3333-333333333333"),
                "inspectra-demo", 2,
                java.util.UUID.fromString("22222222-2222-2222-2222-222222222222"),
                "DRONE-600", "C2");
    }

    @Test
    void resultatSliceEnvoieVersInbox() throws Exception {
        consumer.resultatActivation("""
            {"eventId":"44444444-4444-4444-4444-444444444444",
             "commandeId":"11111111-1111-1111-1111-111111111111",
             "elementId":"22222222-2222-2222-2222-222222222222",
             "clientId":"inspectra-demo", "etatConfiguration":"ACTIF", "erreur":null}
            """);
        verify(projection).enregistrerResultat(
                java.util.UUID.fromString("44444444-4444-4444-4444-444444444444"),
                java.util.UUID.fromString("11111111-1111-1111-1111-111111111111"),
                java.util.UUID.fromString("22222222-2222-2222-2222-222222222222"),
                "inspectra-demo", "ACTIF", null);
    }
}
