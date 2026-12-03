package com.candronex.slices.domain;

/**
 * Une slice offerte par CanDroneX, exprimée dans les termes du domaine.
 * Aucune dépendance vers free5GC : c'est l'adaptateur qui la traduit en modèle 3GPP.
 *
 * @param name        nom métier (ex. « commande-controle », « imagerie »)
 * @param sst         Slice/Service Type (1 = eMBB, 2 = URLLC, 3 = MIoT)
 * @param sd          Slice Differentiator, 6 caractères hexadécimaux
 * @param dnn         Data Network Name utilisé par la session PDU de cette slice
 * @param fiveQi      5QI du flux QoS par défaut (non-GBR)
 * @param arpPriority priorité ARP (1 = la plus haute, 15 = la plus basse)
 * @param uplink      débit maximal agrégé de session, montant (ex. « 10 Mbps »)
 * @param downlink    débit maximal agrégé de session, descendant
 */
public record SliceDefinition(
        String name,
        int sst,
        String sd,
        String dnn,
        int fiveQi,
        int arpPriority,
        String uplink,
        String downlink) {

    public SliceDefinition {
        if (sst < 1 || sst > 255) {
            throw new IllegalArgumentException("SST hors plage (1..255) : " + sst);
        }
        if (sd == null || !sd.matches("[0-9A-Fa-f]{6}")) {
            throw new IllegalArgumentException("SD doit compter 6 caractères hexadécimaux : " + sd);
        }
        if (arpPriority < 1 || arpPriority > 15) {
            throw new IllegalArgumentException("Priorité ARP hors plage (1..15) : " + arpPriority);
        }
        sd = sd.toLowerCase();
    }

    /** Clé S-NSSAI au format attendu par free5GC : SST sur 2 chiffres hexa suivi du SD (ex. « 02000001 »). */
    public String snssaiKey() {
        return String.format("%02x%s", sst, sd);
    }

    @Override
    public String toString() {
        return "%s (SST=%d, SD=%s, DNN=%s, 5QI=%d)".formatted(name, sst, sd, dnn, fiveQi);
    }
}
