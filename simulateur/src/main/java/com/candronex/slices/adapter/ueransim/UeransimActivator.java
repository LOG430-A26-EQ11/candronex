package com.candronex.slices.adapter.ueransim;

import com.candronex.slices.domain.DroneSubscriber;
import com.candronex.slices.domain.SliceDefinition;
import com.candronex.slices.domain.SliceSession;
import com.candronex.slices.port.RadioPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/**
 * Adaptateur du port {@link RadioPort} : les drones simulés par UERANSIM, dans Docker, sur le réseau d'Open5GS.
 * Un seul gNB partagé annonce les slices ; chaque drone a son conteneur UE, qui ouvre lui-même une session
 * par slice. Une slice est active quand {@code nr-cli ps-list} lui donne une adresse.
 */
@Component
public class UeransimActivator implements RadioPort {

    private static final Logger log = LoggerFactory.getLogger(UeransimActivator.class);
    private static final String GNB_READY = "NG Setup procedure is successful";
    private static final String NOT_SUBSCRIBED = "DNN_NOT_SUPPORTED_OR_NOT_SUBSCRIBED";
    private static final String SESSION_FAILED = "PDU Session Establishment procedure failure";
    /** Laisse à l'AMF et au SMF le temps de fermer les sessions après un « switch-off ». */
    private static final long SWITCH_OFF_GRACE_MS = 2000;

    private final UeransimProperties sim;

    public UeransimActivator(UeransimProperties sim) {
        this.sim = sim;
    }


    private UeransimProperties startSharedGnb(String plmnId, List<SliceDefinition> slices) throws IOException {
        UeransimDocker docker = new UeransimDocker(sim.withContainer(gnbContainer()));
        docker.recreate();
        UeransimProperties endpoints = sim.reachableGnb(docker.amfIp(), docker.containerIp());

        Path dir = Files.createTempDirectory("candronex-ueransim");
        Path gnbConfig = dir.resolve("candronex-gnb.yaml");
        Files.writeString(gnbConfig, UeransimConfig.gnb(plmnId, slices, endpoints));
        docker.copy(gnbConfig, UeransimDocker.GNB_CONFIG);

        log.info("Démarrage du gNB partagé dans {} vers l'AMF {}:{}",
                gnbContainer(), endpoints.amfIp(), endpoints.amfPort());
        docker.startInBackground(UeransimDocker.GNB_BIN, UeransimDocker.GNB_CONFIG, UeransimDocker.GNB_LOG);
        Process gnbLog = docker.follow(UeransimDocker.GNB_LOG);
        try {
            waitForLine(gnbLog, GNB_READY, "gnb");
        } catch (RuntimeException e) {
            gnbLog.destroy();
            throw e;
        }
        return endpoints;
    }


    /**
     * Recrée le conteneur UE du drone et lance {@code nr-ue} sans attendre ses sessions.
     * Un UE encore attaché est d'abord éteint proprement pour que le réseau ferme ses sessions.
     */
    private UeransimDocker launchUe(DroneSubscriber drone, String plmnId, List<SliceDefinition> slices,
                                    UeransimProperties endpoints) throws IOException {
        UeransimDocker docker = new UeransimDocker(sim.withContainer(containerName(drone)));
        if (switchOff(docker, drone)) {
            graceAfterSwitchOff();
        }
        docker.recreate();

        Path dir = Files.createTempDirectory("candronex-ueransim");
        Path ueConfig = dir.resolve("candronex-ue.yaml");
        Files.writeString(ueConfig, UeransimConfig.ue(drone, plmnId, slices, endpoints));
        docker.copy(ueConfig, UeransimDocker.UE_CONFIG);

        log.info("Attache de {} avec {} session(s) dans {} vers le gNB {}",
                drone.supi(), slices.size(), containerName(drone), endpoints.gnbIp());
        docker.startInBackground(UeransimDocker.UE_BIN, UeransimDocker.UE_CONFIG, UeransimDocker.UE_LOG);
        return docker;
    }

    @Override
    public boolean start(DroneSubscriber drone, List<DroneSubscriber> fleet, String plmnId) {
        requireDocker();
        try {
            new UeransimDocker(sim).prepareImage();
            UeransimDocker ue = new UeransimDocker(sim.withContainer(containerName(drone)));
            if (ue.running() && responds(ue, drone)) {
                log.info("Drone {} déjà allumé (conteneur {})", drone.supi(), containerName(drone));
                return false;
            }
            List<DroneSubscriber> withDrone = new ArrayList<>(fleet);
            if (!withDrone.contains(drone)) {
                withDrone.add(drone);
            }
            UeransimProperties endpoints = runningGnbOrStart(plmnId, withDrone);
            launchUe(drone, plmnId, drone.slices(), endpoints);
            log.info("Drone {} allumé : il ouvre lui-même ses sessions {}", drone.supi(),
                    drone.slices().stream().map(SliceDefinition::dnn).toList());
            return true;
        } catch (IOException e) {
            throw new IllegalStateException("Impossible d'allumer " + drone.supi(), e);
        }
    }

    @Override
    public boolean powered(DroneSubscriber drone) {
        if (!sim.docker()) {
            return false;
        }
        UeransimDocker ue = new UeransimDocker(sim.withContainer(containerName(drone)));
        return ue.running() && responds(ue, drone);
    }

    /** {@code nr-cli ps-release} : l'UE demande au réseau de fermer cette session, le SMF la retire. */
    @Override
    public void closeSession(DroneSubscriber drone, SliceDefinition slice) {
        requireDocker();
        UeransimDocker docker = new UeransimDocker(sim.withContainer(containerName(drone)));
        for (UeSessionList.Entry entry : UeSessionList.parse(docker.psList(drone.supi()))) {
            if (entry.apn().equalsIgnoreCase(slice.dnn())) {
                docker.cli(drone.supi(), "ps-release " + entry.id());
                log.info("Session {} ({}) fermée pour {}", entry.id(), slice.dnn(), drone.supi());
            }
        }
    }

    /** Le gNB partagé s'il a déjà réussi son NG Setup ; sinon il est (re)démarré. */
    /**
     * Le gNB partagé. Normalement c'est le service {@code gnb} du docker-compose.yaml : s'il démarre encore,
     * on attend son NG Setup. Sinon, en secours, le serveur le crée lui-même avec les slices de la flotte.
     */
    private UeransimProperties runningGnbOrStart(String plmnId, List<DroneSubscriber> fleet) throws IOException {
        UeransimDocker gnb = new UeransimDocker(sim.withContainer(gnbContainer()));
        if (gnb.running()) {
            if (!gnb.gnbLog().contains(GNB_READY)) {
                log.info("Attente du NG Setup du gNB partagé {}", gnbContainer());
                Process gnbLog = gnb.follow(UeransimDocker.GNB_LOG);
                try {
                    waitForLine(gnbLog, GNB_READY, "gnb");
                } catch (RuntimeException e) {
                    gnbLog.destroy();
                    throw e;
                }
            }
            return sim.reachableGnb(gnb.amfIp(), gnb.containerIp());
        }
        log.warn("Le gNB partagé {} ne tourne pas (service gnb du compose ?) : le serveur le démarre lui-même",
                gnbContainer());
        return startSharedGnb(plmnId, union(fleet));
    }

    /**
     * Éteint proprement tous les drones créés par ce simulateur (étiquette {@code candronex.role=drone}) :
     * désenregistrement, puis suppression du conteneur.
     *
     * @return le nombre de conteneurs supprimés
     */
    public int releaseAll() {
        List<String> containers = UeransimDocker.containersWithRole("drone");
        boolean switchedOff = false;
        for (String container : containers) {
            UeransimDocker ue = new UeransimDocker(sim.withContainer(container));
            for (String node : ue.nodes()) {
                try {
                    ue.cli(node, "deregister switch-off");
                    switchedOff = true;
                } catch (IllegalStateException e) {
                    log.info("Pas de désenregistrement pour {} : {}", node, e.getMessage());
                }
            }
        }
        if (switchedOff) {
            graceAfterSwitchOff();
        }
        for (String container : containers) {
            new UeransimDocker(sim.withContainer(container)).discard();
        }
        if (!containers.isEmpty()) {
            log.info("{} drone(s) éteint(s) : {}", containers.size(), containers);
        }
        return containers.size();
    }

    private static boolean responds(UeransimDocker docker, DroneSubscriber drone) {
        try {
            docker.cli(drone.supi(), "status");
            return true;
        } catch (IllegalStateException e) {
            return false;
        }
    }

    /**
     * {@code nr-cli deregister switch-off} : l'UE annonce qu'il s'éteint, l'AMF libère ses sessions
     * et le SMF les ferme. Sans cela, supprimer le conteneur laisserait les sessions ouvertes côté réseau.
     *
     * @return vrai si la demande a été envoyée à un UE qui tournait
     */
    private static boolean switchOff(UeransimDocker docker, DroneSubscriber drone) {
        if (!docker.running()) {
            return false;
        }
        try {
            docker.cli(drone.supi(), "deregister switch-off");
            log.info("Désenregistrement (switch-off) de {}", drone.supi());
            return true;
        } catch (IllegalStateException e) {
            log.info("Pas de désenregistrement pour {} : {}", drone.supi(), e.getMessage());
            return false;
        }
    }

    private static void graceAfterSwitchOff() {
        try {
            Thread.sleep(SWITCH_OFF_GRACE_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static List<SliceDefinition> union(List<DroneSubscriber> drones) {
        Map<String, SliceDefinition> slices = new LinkedHashMap<>();
        for (DroneSubscriber drone : drones) {
            for (SliceDefinition slice : drone.slices()) {
                slices.putIfAbsent(slice.snssaiKey(), slice);
            }
        }
        if (slices.isEmpty()) {
            throw new IllegalArgumentException("Au moins une slice est requise");
        }
        return List.copyOf(slices.values());
    }

    @Override
    public void release(DroneSubscriber drone) {
        requireDocker();
        UeransimDocker ue = new UeransimDocker(sim.withContainer(containerName(drone)));
        if (switchOff(ue, drone)) {
            graceAfterSwitchOff();
        }
        ue.discard();
        log.info("Sessions fermées pour {} (conteneur {})", drone.supi(), containerName(drone));
    }

    @Override
    public List<SliceSession> activeSlices(DroneSubscriber drone) {
        if (!sim.docker()) {
            log.warn("L'état des sessions n'est lisible qu'avec ueransim.launch=docker");
            return UeSessionList.read(drone.slices(), "");
        }
        String psList = new UeransimDocker(sim.withContainer(containerName(drone))).psList(drone.supi());
        return UeSessionList.read(drone.slices(), psList);
    }

    /**
     * {@code nr-cli ps-establish} dans l'UE qui tourne déjà. Le réseau répond en quelques secondes,
     * parfois après une retransmission T3580 (16 s). Un refus de l'AMF arrête l'attente tout de suite.
     */
    @Override
    public void addSession(DroneSubscriber drone, SliceDefinition slice) {
        requireDocker();
        UeransimDocker docker = new UeransimDocker(sim.withContainer(containerName(drone)));
        try {
            docker.cli(drone.supi(), "status");
        } catch (IllegalStateException e) {
            throw new IllegalStateException(
                    "L'UE de " + drone.supi() + " ne tourne pas. L'attacher d'abord avec ueransim_replace_sessions.", e);
        }
        if (hasActive(docker.psList(drone.supi()), slice)) {
            log.info("Slice {} déjà active pour {}", slice.name(), drone.supi());
            return;
        }
        int logStart = docker.ueLog().length();
        docker.cli(drone.supi(), "ps-establish IPv4 --sst %d --sd 0x%s --dnn %s"
                .formatted(slice.sst(), slice.sd(), slice.dnn()));
        long deadline = System.currentTimeMillis() + sim.timeout().toMillis();
        while (System.currentTimeMillis() < deadline) {
            pause();
            String psList = docker.psList(drone.supi());
            if (hasActive(psList, slice)) {
                log.info("Session {} ajoutée pour {} sans fermer les autres", slice.dnn(), drone.supi());
                return;
            }
            String logText = docker.ueLog();
            String fresh = logText.substring(Math.min(logStart, logText.length()));
            if (fresh.contains(NOT_SUBSCRIBED)) {
                releasePending(docker, drone, slice);
                throw new IllegalStateException(
                        "L'AMF refuse " + slice.dnn() + " pour " + drone.supi()
                                + " : il garde l'abonnement lu à l'enregistrement de l'UE. Vérifier que la slice est"
                                + " souscrite, puis relancer avec reregister=true (les sessions en cours sont rouvertes).");
            }
            if (fresh.contains(SESSION_FAILED)) {
                releasePending(docker, drone, slice);
                throw new IllegalStateException("Le réseau n'a pas ouvert la session " + slice.dnn() + " pour " + drone.supi());
            }
        }
        releasePending(docker, drone, slice);
        throw new IllegalStateException(
                "Pas de session " + slice.dnn() + " après " + sim.timeout().toSeconds() + "s pour " + drone.supi());
    }

    private static boolean hasActive(String psList, SliceDefinition slice) {
        return UeSessionList.parse(psList).stream()
                .anyMatch(entry -> entry.active() && entry.apn().equalsIgnoreCase(slice.dnn()));
    }

    /** Une demande restée en attente serait retransmise par l'UE : on la retire. */
    private static void releasePending(UeransimDocker docker, DroneSubscriber drone, SliceDefinition slice) {
        for (UeSessionList.Entry entry : UeSessionList.parse(docker.psList(drone.supi()))) {
            if (!entry.active() && entry.apn().equalsIgnoreCase(slice.dnn())) {
                try {
                    docker.cli(drone.supi(), "ps-release " + entry.id());
                } catch (IllegalStateException e) {
                    log.info("Session {} non retirée : {}", entry.id(), e.getMessage());
                }
            }
        }
    }

    private static void pause() {
        try {
            Thread.sleep(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Ajout de session interrompu", e);
        }
    }

    private void requireDocker() {
        if (!sim.docker()) {
            throw new IllegalStateException("La désactivation n'est disponible qu'avec ueransim.launch=docker");
        }
    }

    private String containerName(DroneSubscriber drone) {
        return sim.container() + "-" + drone.imsi().substring(drone.imsi().length() - 4);
    }

    private String gnbContainer() {
        return sim.container() + "-gnb";
    }





    private void waitForLine(Process process, String marker, String label) {
        CompletableFuture<String> ready = new CompletableFuture<>();
        drain(process, label, ready, line -> {
            if (line.contains(marker)) {
                ready.complete(line);
            } else if (failed(line)) {
                ready.completeExceptionally(new IllegalStateException(line.trim()));
            }
        });
        await(process, ready);
    }


    /** Le processus suivi est {@code tail} : le binaire tourne déjà détaché dans le conteneur. */
    private void await(Process process, CompletableFuture<String> ready) {
        try {
            String line = ready.get(sim.timeout().toMillis(), TimeUnit.MILLISECONDS);
            log.info("UERANSIM prêt : {}", line.trim());
            process.destroy();
        } catch (TimeoutException e) {
            process.destroy();
            throw new IllegalStateException(
                    "Pas de session après " + sim.timeout().toSeconds()
                            + "s. L'interface TUN de UERANSIM exige Linux.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroy();
            throw new IllegalStateException("Activation interrompue", e);
        } catch (ExecutionException e) {
            process.destroy();
            Throwable cause = e.getCause() == null ? e : e.getCause();
            throw new IllegalStateException(cause.getMessage(), cause);
        }
    }

    private static void drain(Process process, String label, CompletableFuture<String> ready, Consumer<String> onLine) {
        Thread reader = new Thread(() -> {
            try (BufferedReader lines = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = lines.readLine()) != null) {
                    log.info("[ueransim-{}] {}", label, line);
                    if (!ready.isDone()) {
                        onLine.accept(line);
                    }
                }
                if (!ready.isDone()) {
                    ready.completeExceptionally(new IllegalStateException(
                            "UERANSIM (" + label + ") s'est terminé sans ouvrir de session (code " + process.exitValue() + ")"));
                }
            } catch (IOException e) {
                ready.completeExceptionally(e);
            }
        }, "ueransim-" + label);
        reader.setDaemon(true);
        reader.start();
    }

    private static boolean failed(String line) {
        return line.contains("is failed") || line.contains("could not be setup");
    }
}
