package com.candronex.slices.adapter.ueransim;

import com.candronex.slices.domain.DroneSubscriber;
import com.candronex.slices.domain.SliceDefinition;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UeransimConfigTest {

    private static final SliceDefinition C2 =
            new SliceDefinition("commande-controle", 2, "000001", "dronecmd", 80, 1, "10 Mbps", "10 Mbps");
    private static final SliceDefinition IMG =
            new SliceDefinition("imagerie", 1, "000002", "droneimg", 9, 8, "50 Mbps", "200 Mbps");
    private static final DroneSubscriber DRONE = new DroneSubscriber(
            "208930000000101", "0900000101",
            "8baf473f2f8fd09487cccbd7097c6862", "8e27b6af0e692e750f32667a3b14605d",
            List.of(C2, IMG));
    private static final UeransimProperties SIM = new UeransimProperties(
            "/opt/UERANSIM", "10.100.200.5", 38412, "192.168.1.20", 1, Duration.ofSeconds(60),
            null, null, null, null, null, null, null);

    @Test
    void leGnbAnnonceLesDeuxSlices() {
        String yaml = UeransimConfig.gnb("20893", List.of(C2, IMG), SIM);

        assertThat(yaml).contains("mcc: '208'");
        assertThat(yaml).contains("mnc: '93'");
        assertThat(yaml).contains("address: 10.100.200.5");
        assertThat(yaml).contains("linkIp: 192.168.1.20");
        assertThat(yaml).contains("ngapIp: 192.168.1.20");
        assertThat(yaml).contains("sst: 2");
        assertThat(yaml).contains("sd: '000001'");
        assertThat(yaml).contains("sst: 1");
        assertThat(yaml).contains("sd: '000002'");
    }

    @Test
    void lUeOuvreUneSessionParSliceEtLaPremiereEstLaSliceParDefaut() {
        String yaml = UeransimConfig.ue(DRONE, "20893", List.of(C2, IMG), SIM);

        assertThat(yaml).contains("supi: 'imsi-208930000000101'");
        assertThat(yaml).contains("op: '8e27b6af0e692e750f32667a3b14605d'");
        assertThat(yaml).contains("apn: dronecmd");
        assertThat(yaml).contains("apn: droneimg");
        assertThat(yaml).contains("""
                default-nssai:
                  - sst: 2
                    sd: '000001'
                """);
        assertThat(yaml).doesNotContain("default-nssai:\n  - sst: 1");
    }

    @Test
    void lUeAnnonceToutesSesSlicesMemeAvecUneSeuleSession() {
        String yaml = UeransimConfig.ue(DRONE, "20893", List.of(IMG), SIM);

        assertThat(yaml).contains("apn: droneimg");
        assertThat(yaml).doesNotContain("apn: dronecmd");
        assertThat(yaml).contains("""
                configured-nssai:
                  - sst: 2
                    sd: '000001'
                  - sst: 1
                    sd: '000002'
                default-nssai:
                  - sst: 1
                    sd: '000002'
                """);
    }

    @Test
    void leGnbPartageEstJointParSonAdresseDocker() {
        UeransimProperties endpoints = SIM.reachableGnb("10.33.33.20", "10.33.33.30");

        String gnb = UeransimConfig.gnb("20893", List.of(C2, IMG), endpoints);
        String ue = UeransimConfig.ue(DRONE, "20893", List.of(C2, IMG), endpoints);

        assertThat(gnb).contains("linkIp: 10.33.33.30");
        assertThat(gnb).contains("ngapIp: 10.33.33.30");
        assertThat(gnb).contains("gtpIp: 10.33.33.30");
        assertThat(gnb).contains("address: 10.33.33.20");
        assertThat(ue).contains("""
                gnbSearchList:
                  - 10.33.33.30
                """);
    }

    @Test
    void refuseUnImsiHorsPlmn() {
        assertThatThrownBy(() -> UeransimConfig.ue(DRONE, "00101", List.of(C2), SIM))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
