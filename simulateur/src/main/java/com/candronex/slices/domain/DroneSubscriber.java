package com.candronex.slices.domain;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * Le drone vu comme abonné du réseau 5G (son module radio porte une carte SIM/USIM),
 * avec les slices qui lui sont configurées. Un drone tout juste enregistré n'en a aucune :
 * l'enregistrement (config/drones.yaml) et la configuration des slices (config/slices.yaml)
 * sont deux étapes distinctes.
 *
 * @param imsi   identifiant permanent de l'abonné, 15 chiffres (ex. « 208930000000001 »)
 * @param msisdn numéro public, chiffres seulement (ex. « 0900000001 »)
 * @param k      clé permanente K (32 caractères hexadécimaux)
 * @param opc    OPc dérivé de l'OP opérateur (32 caractères hexadécimaux)
 * @param slices slices configurées, éventuellement aucune ; la première devient la slice par défaut
 */
public record DroneSubscriber(
        String imsi,
        String msisdn,
        String k,
        String opc,
        List<@NotNull @Valid SliceDefinition> slices) {

    public DroneSubscriber {
        if (imsi == null || !imsi.matches("\\d{15}")) {
            throw new IllegalArgumentException("L'IMSI doit compter 15 chiffres : " + imsi);
        }
        if (msisdn == null || !msisdn.matches("\\d{1,15}")) {
            throw new IllegalArgumentException("MSISDN invalide : " + msisdn);
        }
        if (k == null || !k.matches("[0-9A-Fa-f]{32}") || opc == null || !opc.matches("[0-9A-Fa-f]{32}")) {
            throw new IllegalArgumentException("K et OPc doivent compter 32 caractères hexadécimaux");
        }
        slices = slices == null ? List.of() : List.copyOf(slices);
    }

    /** Vrai si au moins une slice est configurée : sans slice, l'AMF refuserait le drone. */
    public boolean configured() {
        return !slices.isEmpty();
    }

    /** Le même drone avec d'autres slices. */
    public DroneSubscriber withSlices(List<SliceDefinition> newSlices) {
        return new DroneSubscriber(imsi, msisdn, k, opc, newSlices);
    }

    /** Identifiant SUPI au format attendu par la WebConsole : « imsi-<15 chiffres> ». */
    public String supi() {
        return "imsi-" + imsi;
    }
}
