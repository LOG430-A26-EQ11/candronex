package com.candronex.slices.adapter.ueransim;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Où lancer UERANSIM et comment joindre l'AMF Open5GS.
 *
 * @param home      clone compilé, seulement pour {@code launch=local}
 * @param amfIp     adresse N2 de l'AMF ; {@code 127.0.0.1} en mode docker signifie « résoudre amfName »
 * @param amfPort   port SCTP de l'AMF (38412)
 * @param gnbIp     adresse NGAP/GTP du gNB, joignable par l'AMF et l'UPF
 * @param tac       tracking area, identique à celle de l'AMF Open5GS
 * @param timeout   délai d'attente du gNB, puis des sessions PDU
 * @param launch    {@code docker} (défaut) ou {@code local}
 * @param image     image qui contient {@code /opt/UERANSIM/build/nr-gnb} et {@code nr-ue}
 * @param network   réseau Docker d'Open5GS
 * @param container nom du conteneur créé pour le gNB et l'UE
 * @param context   dossier du Dockerfile, relatif au répertoire de lancement
 * @param amfName   nom DNS du conteneur AMF sur ce réseau
 * @param linkIp    adresse où l'UE joint le gNB ; dans le conteneur, {@code 127.0.0.1}
 */
@ConfigurationProperties(prefix = "ueransim")
public record UeransimProperties(
        String home,
        String amfIp,
        int amfPort,
        String gnbIp,
        int tac,
        Duration timeout,
        String launch,
        String image,
        String network,
        String container,
        String context,
        String amfName,
        String linkIp) {

    public UeransimProperties {
        if (home == null) {
            home = "";
        }
        if (amfIp == null || amfIp.isBlank()) {
            amfIp = "127.0.0.1";
        }
        if (amfPort == 0) {
            amfPort = 38412;
        }
        if (gnbIp == null || gnbIp.isBlank()) {
            gnbIp = "127.0.0.1";
        }
        if (tac == 0) {
            tac = 1;
        }
        if (timeout == null) {
            timeout = Duration.ofSeconds(60);
        }
        if (launch == null || launch.isBlank()) {
            launch = "docker";
        }
        if (!launch.equals("docker") && !launch.equals("local")) {
            throw new IllegalArgumentException("ueransim.launch doit être docker ou local : " + launch);
        }
        if (image == null || image.isBlank()) {
            image = "candronex-ueransim:local";
        }
        if (network == null) {
            network = "";
        }
        if (container == null || container.isBlank()) {
            container = "candronex-ueransim";
        }
        if (context == null || context.isBlank()) {
            context = "docker/ueransim";
        }
        if (amfName == null || amfName.isBlank()) {
            amfName = "amf";
        }
        if (linkIp == null || linkIp.isBlank()) {
            linkIp = gnbIp;
        }
    }

    /**
     * Un gNB pour tous les drones : l'UE, l'AMF et l'UPF le joignent à son adresse sur le réseau Docker.
     */
    public UeransimProperties reachableGnb(String resolvedAmfIp, String gnbIp) {
        return new UeransimProperties(
                home, resolvedAmfIp, amfPort, gnbIp, tac, timeout,
                launch, image, network, container, context, amfName, gnbIp);
    }

    public UeransimProperties withContainer(String containerName) {
        return new UeransimProperties(
                home, amfIp, amfPort, gnbIp, tac, timeout,
                launch, image, network, containerName, context, amfName, linkIp);
    }

    public boolean docker() {
        return "docker".equals(launch);
    }
}
