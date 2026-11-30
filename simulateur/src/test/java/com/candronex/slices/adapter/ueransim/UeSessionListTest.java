package com.candronex.slices.adapter.ueransim;

import com.candronex.slices.domain.SliceDefinition;
import com.candronex.slices.domain.SliceSession;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class UeSessionListTest {

    private static final SliceDefinition C2 =
            new SliceDefinition("commande-controle", 2, "000001", "dronecmd", 80, 1, "10 Mbps", "10 Mbps");
    private static final SliceDefinition IMG =
            new SliceDefinition("imagerie", 1, "000002", "droneimg", 9, 8, "50 Mbps", "200 Mbps");

    @Test
    void chaqueSessionRetrouveSaSliceParSonDnn() {
        String psList = """
                PDU Session1:\s
                 state: PS-ACTIVE
                 session-type: IPv4
                 apn: dronecmd
                 address: 10.45.0.7
                PDU Session2:\s
                 state: PS-ACTIVE
                 session-type: IPv4
                 apn: droneimg
                 address: 10.46.0.7
                """;

        List<SliceSession> sessions = UeSessionList.read(List.of(C2, IMG), psList);

        assertThat(sessions).containsExactly(
                new SliceSession("commande-controle", "dronecmd", true, "10.45.0.7"),
                new SliceSession("imagerie", "droneimg", true, "10.46.0.7"));
    }

    @Test
    void uneSeuleSessionDImagerieNEstPasPrisePourLaCommande() {
        String psList = """
                PDU Session1:\s
                 state: PS-ACTIVE
                 apn: droneimg
                 address: 10.46.0.3
                """;

        List<SliceSession> sessions = UeSessionList.read(List.of(C2, IMG), psList);

        assertThat(sessions).containsExactly(
                new SliceSession("commande-controle", "dronecmd", false, null),
                new SliceSession("imagerie", "droneimg", true, "10.46.0.3"));
    }

    @Test
    void uneSessionEnAttenteEstInactive() {
        String psList = """
                PDU Session1:\s
                 state: PS-ACTIVE
                 apn: droneimg
                 address: 10.46.0.9
                PDU Session2:\s
                 state: PS-ACTIVE-PENDING
                 apn: dronecmd
                 address: null
                """;

        List<UeSessionList.Entry> entries = UeSessionList.parse(psList);
        List<SliceSession> sessions = UeSessionList.read(List.of(C2, IMG), psList);

        assertThat(entries).extracting(UeSessionList.Entry::id).containsExactly(1, 2);
        assertThat(entries.get(1).active()).isFalse();
        assertThat(sessions.get(0).active()).isFalse();
        assertThat(sessions.get(1).address()).isEqualTo("10.46.0.9");
    }

    @Test
    void sansUeToutesLesSlicesSontInactives() {
        List<SliceSession> sessions = UeSessionList.read(List.of(C2, IMG), "");

        assertThat(sessions).extracting(SliceSession::active).containsExactly(false, false);
    }
}
