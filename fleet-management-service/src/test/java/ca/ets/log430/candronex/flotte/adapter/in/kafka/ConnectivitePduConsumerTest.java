package ca.ets.log430.candronex.flotte.adapter.in.kafka;

import ca.ets.log430.candronex.flotte.adapter.out.persistence.SessionsPduWriter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class ConnectivitePduConsumerTest {
    private final SessionsPduWriter sessions = mock(SessionsPduWriter.class);
    private final ConnectivitePduConsumer consumer = new ConnectivitePduConsumer(sessions, new ObjectMapper());

    @Test
    void enregistreUneFermetureAssocieeALaSessionObservee() throws Exception {
        UUID event = UUID.randomUUID();
        UUID session = UUID.randomUUID();
        var debut = OffsetDateTime.parse("2026-12-03T12:00:00Z");
        var fin = debut.plusSeconds(4);
        consumer.recevoir("""
                {"event":"PDU_SES_REL","eventId":"%s","supi":"imsi-208930000000101","dnn":"dronecmd",
                 "sessionId":"%s","sessionStartedAt":"%s","timeStamp":"%s"}
                """.formatted(event, session, debut, fin));

        verify(sessions).enregistrer(event, "208930000000101", "dronecmd", session, debut, fin, "DISCONNECTED");
    }

    @Test
    void aucunSignalSansIdentiteDeSessionNeChangeLaConnectivite() throws Exception {
        consumer.recevoir("{\"event\":\"DRONE_ACTIVATED\"}");
        consumer.recevoir("{\"event\":\"PDU_SES_REL\",\"pduSessionId\":1}");
        verifyNoInteractions(sessions);
    }
}
