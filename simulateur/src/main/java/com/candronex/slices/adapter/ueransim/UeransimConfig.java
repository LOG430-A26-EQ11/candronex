package com.candronex.slices.adapter.ueransim;

import com.candronex.slices.domain.DroneSubscriber;
import com.candronex.slices.domain.SliceDefinition;

import java.util.List;

/**
 * Fichiers YAML de UERANSIM : un gNB qui annonce les slices,
 * et un UE qui ouvre une session PDU sur chacune des siennes.
 */
public final class UeransimConfig {

    private static final String IMEISV = "4370816125816151";

    private UeransimConfig() {
    }

    public static String gnb(String plmnId, List<SliceDefinition> slices, UeransimProperties sim) {
        return gnb(plmnId, slices, sim, 1);
    }

    /** {@code gnbNumber} commence à 1. Deux drones ne peuvent pas annoncer le même gNB. */
    public static String gnb(String plmnId, List<SliceDefinition> slices, UeransimProperties sim, int gnbNumber) {
        String mcc = mcc(plmnId);
        String mnc = mnc(plmnId);
        String nci = String.format("0x%09x", 0x10L * gnbNumber);
        return """
                mcc: '%s'
                mnc: '%s'
                nci: '%s'
                idLength: 32
                tac: %d
                linkIp: %s
                ngapIp: %s
                gtpIp: %s
                amfConfigs:
                  - address: %s
                    port: %d
                slices:
                %s
                ignoreStreamIds: true
                """.formatted(
                mcc, mnc, nci, sim.tac(),
                sim.linkIp(), sim.gnbIp(), sim.gnbIp(),
                sim.amfIp(), sim.amfPort(),
                slicesYaml(slices, "  - "));
    }

    /**
     * {@code slices} donne les sessions ouvertes au démarrage. {@code configured-nssai} annonce toutes
     * les slices du drone : l'AMF n'autorise que celles souscrites, et une autre session pourra
     * s'ajouter plus tard sans réenregistrer l'UE.
     */
    public static String ue(DroneSubscriber drone, String plmnId, List<SliceDefinition> slices, UeransimProperties sim) {
        if (slices == null || slices.isEmpty()) {
            throw new IllegalArgumentException("Au moins une slice est requise");
        }
        requirePlmn(drone, plmnId);
        String mcc = mcc(plmnId);
        String mnc = mnc(plmnId);
        return """
                supi: '%s'
                mcc: '%s'
                mnc: '%s'
                key: '%s'
                op: '%s'
                opType: 'OPC'
                amf: '8000'
                imeisv: '%s'
                gnbSearchList:
                  - %s
                uacAic:
                  mps: false
                  mcs: false
                uacAcc:
                  normalClass: 0
                  class11: false
                  class12: false
                  class13: false
                  class14: false
                  class15: false
                sessions:
                %s
                configured-nssai:
                %s
                default-nssai:
                %s
                integrity:
                  IA1: true
                  IA2: true
                  IA3: true
                ciphering:
                  EA1: true
                  EA2: true
                  EA3: true
                integrityMaxRate:
                  uplink: 'full'
                  downlink: 'full'
                """.formatted(
                drone.supi(), mcc, mnc, drone.k(), drone.opc(), IMEISV, sim.linkIp(),
                sessionsYaml(slices),
                slicesYaml(drone.slices(), "  - "),
                slicesYaml(List.of(slices.get(0)), "  - "));
    }

    private static String sessionsYaml(List<SliceDefinition> slices) {
        StringBuilder out = new StringBuilder();
        for (SliceDefinition slice : slices) {
            out.append("""
                      - type: 'IPv4'
                        apn: %s
                        slice:
                          sst: %d
                          sd: '%s'
                    """.formatted(slice.dnn(), slice.sst(), slice.sd()));
        }
        return out.toString().stripTrailing();
    }

    private static String slicesYaml(List<SliceDefinition> slices, String bullet) {
        StringBuilder out = new StringBuilder();
        for (SliceDefinition slice : slices) {
            out.append(bullet).append("sst: ").append(slice.sst()).append('\n');
            out.append(bullet.replace("-", " ")).append("sd: '").append(slice.sd()).append("'\n");
        }
        return out.toString().stripTrailing();
    }

    private static void requirePlmn(DroneSubscriber drone, String plmnId) {
        if (!drone.imsi().startsWith(plmnId)) {
            throw new IllegalArgumentException(
                    "L'IMSI " + drone.imsi() + " ne commence pas par le PLMN " + plmnId);
        }
    }

    private static String mcc(String plmnId) {
        return plmnId.substring(0, 3);
    }

    private static String mnc(String plmnId) {
        return plmnId.substring(3);
    }
}
