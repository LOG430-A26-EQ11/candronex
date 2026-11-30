package com.candronex.slices.adapter.ueransim;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Conteneur unique pour {@code nr-gnb} et {@code nr-ue}, sur le réseau Docker d'Open5GS.
 * Les deux processus restent dans le conteneur après la fin du programme.
 */
final class UeransimDocker {

    private static final Logger log = LoggerFactory.getLogger(UeransimDocker.class);
    private static final Pattern NETWORK = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.-]*");
    private static final Pattern IPV4 = Pattern.compile("\\d+\\.\\d+\\.\\d+\\.\\d+");

    static final String GNB_BIN = "/opt/UERANSIM/build/nr-gnb";
    static final String UE_BIN = "/opt/UERANSIM/build/nr-ue";
    static final String CLI_BIN = "/opt/UERANSIM/build/nr-cli";
    static final String GNB_CONFIG = "/opt/UERANSIM/config/candronex-gnb.yaml";
    static final String UE_CONFIG = "/opt/UERANSIM/config/candronex-ue.yaml";
    static final String GNB_LOG = "/tmp/candronex-gnb.log";
    /** Étiquette des conteneurs créés par le serveur : {@code drone} pour un UE, {@code gnb} pour le gNB de secours. */
    static final String ROLE_LABEL = "candronex.role";
    static final String UE_LOG = "/tmp/candronex-ue.log";

    private final UeransimProperties sim;

    UeransimDocker(UeransimProperties sim) {
        this.sim = sim;
    }

    void prepareImage() {
        if (imageExists()) {
            return;
        }
        Path context = Path.of(sim.context());
        if (!Files.isRegularFile(context.resolve("Dockerfile"))) {
            throw new IllegalStateException(
                    "Dockerfile introuvable : " + context.toAbsolutePath()
                            + ". Lancer le programme depuis la racine du projet.");
        }
        log.info("Construction de l'image {} (première fois, plusieurs minutes)", sim.image());
        run(List.of("docker", "build", "-t", sim.image(), context.toString()), 30);
    }

    /** Arrête le conteneur de l'ancienne activation à un seul drone, s'il existe encore. */
    void discard() {
        runAllowingFailure(List.of("docker", "rm", "-f", sim.container()));
    }

    /** Remplace un conteneur précédent pour qu'une nouvelle activation reparte d'une session vide. */
    void recreate() {
        if (sim.network().isBlank()) {
            throw new IllegalStateException(
                    "UERANSIM_NETWORK n'est pas défini. C'est le réseau Docker du compose Open5GS (docker network ls).");
        }
        if (!NETWORK.matcher(sim.network()).matches()) {
            throw new IllegalStateException("Nom de réseau Docker invalide : " + sim.network());
        }
        runAllowingFailure(List.of("docker", "rm", "-f", sim.container()));
        run(List.of(
                "docker", "run", "-d",
                "--name", sim.container(),
                "--network", sim.network(),
                "--label", ROLE_LABEL + "=" + (sim.container().endsWith("-gnb") ? "gnb" : "drone"),
                "--cap-add", "NET_ADMIN",
                "--device", "/dev/net/tun",
                sim.image(),
                "sleep", "infinity"), 2);
        log.info("Conteneur {} démarré sur le réseau {}", sim.container(), sim.network());
    }

    /** Vrai si le conteneur existe et tourne. */
    boolean running() {
        try {
            return "true".equals(run(List.of("docker", "inspect", "-f", "{{.State.Running}}", sim.container()), 1));
        } catch (IllegalStateException e) {
            return false;
        }
    }

    String containerIp() {
        String format = "{{with index .NetworkSettings.Networks \"" + sim.network() + "\"}}{{.IPAddress}}{{end}}";
        String ip = run(List.of("docker", "inspect", "-f", format, sim.container()), 1);
        if (!IPV4.matcher(ip).matches()) {
            throw new IllegalStateException(
                    "Pas d'adresse IPv4 pour " + sim.container() + " sur " + sim.network() + " : " + ip);
        }
        return ip;
    }

    /** {@code 127.0.0.1} est l'adresse du Mac : dans le réseau Docker on résout le nom du conteneur AMF. */
    String amfIp() {
        if (!"127.0.0.1".equals(sim.amfIp())) {
            return sim.amfIp();
        }
        String listed;
        try {
            listed = run(List.of("docker", "exec", sim.container(), "getent", "hosts", sim.amfName()), 1);
        } catch (IllegalStateException e) {
            throw new IllegalStateException(
                    "L'AMF « " + sim.amfName() + " » est introuvable sur le réseau " + sim.network()
                            + ". Indiquez UERANSIM_AMF_IP avec l'adresse du conteneur AMF.", e);
        }
        return listed.lines()
                .map(line -> line.split("\\s+", 2)[0])
                .filter(address -> IPV4.matcher(address).matches())
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "Aucune IPv4 pour l'AMF « " + sim.amfName() + " » : " + listed));
    }

    void copy(Path localFile, String containerPath) {
        run(List.of("docker", "cp", localFile.toString(), sim.container() + ":" + containerPath), 1);
    }

    void startInBackground(String binary, String config, String logFile) {
        String script = binary + " -c " + config + " > " + logFile + " 2>&1";
        run(List.of("docker", "exec", "-d", sim.container(), "bash", "-lc", script), 1);
    }

    /** Journal de l'UE, ou une chaîne vide si le conteneur ou le fichier n'existe pas. */
    String ueLog() {
        return readFile(UE_LOG);
    }

    /** Journal du gNB, ou une chaîne vide si le conteneur ou le fichier n'existe pas. */
    String gnbLog() {
        return readFile(GNB_LOG);
    }

    private String readFile(String file) {
        try {
            return run(List.of("docker", "exec", sim.container(), "cat", file), 1);
        } catch (IllegalStateException e) {
            return "";
        }
    }

    /** Noms des conteneurs qui portent {@code candronex.role=role}, en cours ou arrêtés. */
    static List<String> containersWithRole(String role) {
        String out;
        try {
            out = new UeransimDocker(null).run(List.of("docker", "ps", "-a", "--filter",
                    "label=" + ROLE_LABEL + "=" + role, "--format", "{{.Names}}"), 1);
        } catch (IllegalStateException e) {
            return List.of();
        }
        return out.lines().map(String::trim).filter(name -> !name.isEmpty()).toList();
    }

    /** Nœuds UERANSIM de ce conteneur ({@code nr-cli --dump}) : le SUPI de l'UE, ou le nom du gNB. */
    List<String> nodes() {
        try {
            return run(List.of("docker", "exec", sim.container(), CLI_BIN, "--dump"), 1).lines()
                    .map(String::trim).filter(name -> !name.isEmpty()).toList();
        } catch (IllegalStateException e) {
            return List.of();
        }
    }

    /** Commande {@code nr-cli} envoyée à l'UE {@code node} (son SUPI) dans ce conteneur. */
    String cli(String node, String command) {
        return run(List.of("docker", "exec", sim.container(), CLI_BIN, node, "-e", command), 1);
    }

    /** Sessions PDU de l'UE selon {@code nr-cli ps-list}, ou une chaîne vide si l'UE ne répond pas. */
    String psList(String node) {
        try {
            return cli(node, "ps-list");
        } catch (IllegalStateException e) {
            return "";
        }
    }

    Process follow(String logFile) throws IOException {
        String script = "while [ ! -f " + logFile + " ]; do sleep 0.2; done; tail -n +1 -f " + logFile;
        return new ProcessBuilder("docker", "exec", sim.container(), "bash", "-lc", script)
                .redirectErrorStream(true)
                .start();
    }

    private boolean imageExists() {
        try {
            run(List.of("docker", "image", "inspect", sim.image()), 1);
            return true;
        } catch (IllegalStateException e) {
            return false;
        }
    }

    private void runAllowingFailure(List<String> command) {
        try {
            run(command, 1);
        } catch (IllegalStateException e) {
            log.info("Commande ignorée : {}", e.getMessage());
        }
    }

    private String run(List<String> command, int timeoutMinutes) {
        Process process;
        try {
            process = new ProcessBuilder(command).redirectErrorStream(true).start();
        } catch (IOException e) {
            throw new IllegalStateException(
                    "Impossible de lancer « " + command.get(0) + " ». Docker est-il démarré ?", e);
        }
        CompletableFuture<String> outputFuture = CompletableFuture.supplyAsync(() -> read(process));
        boolean finished;
        try {
            finished = process.waitFor(timeoutMinutes, TimeUnit.MINUTES);
        } catch (InterruptedException e) {
            process.destroy();
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Commande interrompue : " + commandLine(command), e);
        }
        if (!finished) {
            process.destroy();
            throw new IllegalStateException("Délai dépassé : " + commandLine(command));
        }
        String output = outputOf(outputFuture);
        if (process.exitValue() != 0) {
            throw new IllegalStateException(commandLine(command) + " a échoué : " + output.trim());
        }
        return output.trim();
    }

    private static String outputOf(CompletableFuture<String> output) {
        try {
            return output.get(1, TimeUnit.MINUTES);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "";
        } catch (ExecutionException | java.util.concurrent.TimeoutException e) {
            return "";
        }
    }

    private static String read(Process process) {
        try (InputStream in = process.getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    private static String commandLine(List<String> command) {
        return String.join(" ", command);
    }
}
