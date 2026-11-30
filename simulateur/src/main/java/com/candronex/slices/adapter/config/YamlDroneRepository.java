package com.candronex.slices.adapter.config;

import com.candronex.slices.CanDroneXProperties;
import com.candronex.slices.domain.DroneSubscriber;
import com.candronex.slices.domain.SliceDefinition;
import com.candronex.slices.port.DroneRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Adaptateur du port {@link DroneRepository} : drones enregistrés et slices configurées, dans deux fichiers séparés :
 * <ul>
 *   <li>{@code drones.yaml} — l'enregistrement : l'identité de chaque drone (IMSI, et au besoin
 *       MSISDN, K, OPc ; sinon les valeurs de {@code defaults}). Aucune slice.</li>
 *   <li>{@code slices.yaml} — la configuration : le catalogue des slices, défini une seule fois,
 *       et les slices de chaque drone, choisies dans ce catalogue.</li>
 * </ul>
 * Les deux fichiers sont relus dès que leur date change. Un fichier invalide laisse la dernière
 * liste valide. L'ancien format (slices écrites dans chaque entrée de drones.yaml) reste lu ;
 * il est converti au nouveau à la première écriture.
 */
@Component
public class YamlDroneRepository implements DroneRepository {

    private static final Logger log = LoggerFactory.getLogger(YamlDroneRepository.class);

    /** Clés de l'UE UERANSIM par défaut, utilisées quand drones.yaml ne donne pas {@code defaults}. */
    static final String DEFAULT_K = "8baf473f2f8fd09487cccbd7097c6862";
    static final String DEFAULT_OPC = "8e27b6af0e692e750f32667a3b14605d";
    static final int MAX_SERIES = 100;

    private final Path dronesFile;
    private final Path slicesFile;
    private volatile Model model;
    private volatile List<DroneSubscriber> drones;
    private FileTime dronesLoadedAt;
    private FileTime slicesLoadedAt;
    private volatile String loadError = "";

    public YamlDroneRepository(CanDroneXProperties cfg) {
        this.dronesFile = cfg.dronesFile().isBlank() ? null : Path.of(cfg.dronesFile()).toAbsolutePath();
        if (dronesFile == null) {
            this.slicesFile = null;
        } else if (cfg.slicesFile().isBlank()) {
            this.slicesFile = dronesFile.resolveSibling("slices.yaml");
        } else {
            this.slicesFile = Path.of(cfg.slicesFile()).toAbsolutePath();
        }
        this.model = Model.fromDrones(cfg.drones());
        this.drones = model.compose();
        if (dronesFile != null && !Files.isRegularFile(dronesFile)) {
            log.warn("Fichier de drones introuvable : {}. Liste de application.yaml utilisée.", dronesFile);
        }
        reloadIfChanged();
    }

    // ------------------------------------------------------------------ lecture

    /** Tous les drones enregistrés, dans l'ordre du fichier, avec leurs slices configurées. */
    @Override
    public List<DroneSubscriber> all() {
        reloadIfChanged();
        return drones;
    }

    public int size() {
        return all().size();
    }

    /** Le catalogue des slices, dans l'ordre du fichier. La première est la slice par défaut d'un drone. */
    @Override
    public List<SliceDefinition> sliceCatalog() {
        reloadIfChanged();
        return model.catalog();
    }


    public DroneSubscriber require(String imsiOrSupi) {
        if (imsiOrSupi == null || imsiOrSupi.isBlank()) {
            throw new IllegalArgumentException("imsi est requis : 15 chiffres, ou le SUPI imsi-<15 chiffres>.");
        }
        List<DroneSubscriber> drones = all();
        for (DroneSubscriber drone : drones) {
            if (drone.imsi().equals(imsiOrSupi) || drone.supi().equals(imsiOrSupi)) {
                return drone;
            }
        }
        String known = drones.isEmpty()
                ? "Aucun drone n'est enregistré."
                : "Drones enregistrés : " + drones.stream().map(DroneSubscriber::imsi).toList() + ".";
        String invalid = loadError.isEmpty()
                ? ""
                : " Un fichier de configuration est invalide, sa dernière version valide est utilisée : " + loadError;
        throw new IllegalArgumentException("Aucun drone enregistré n'a l'IMSI " + imsiOrSupi + ". "
                + known + " L'enregistrer avec drones_register." + invalid);
    }

    /** Le drone enregistré sous cet IMSI ou SUPI, s'il existe. */
    @Override
    public java.util.Optional<DroneSubscriber> find(String imsiOrSupi) {
        if (imsiOrSupi == null) {
            return java.util.Optional.empty();
        }
        return all().stream()
                .filter(d -> d.imsi().equals(imsiOrSupi) || d.supi().equals(imsiOrSupi))
                .findFirst();
    }

    // ------------------------------------------------------------------ écriture

    /**
     * Enregistre {@code count} drones d'IMSI consécutifs à partir de {@code imsi}, sans slice.
     * Les clés et le MSISDN prennent les valeurs par défaut, sauf {@code msisdn} pour un drone seul.
     *
     * @return les drones ajoutés ; un IMSI déjà enregistré est ignoré
     */
    public synchronized List<DroneSubscriber> register(String imsi, String msisdn, int count) {
        if (count < 1 || count > MAX_SERIES) {
            throw new IllegalArgumentException("count doit être entre 1 et " + MAX_SERIES + ".");
        }
        if (count > 1 && msisdn != null && !msisdn.isBlank()) {
            throw new IllegalArgumentException("msisdn ne s'applique qu'à un seul drone ; pour une série il est dérivé de l'IMSI.");
        }
        String start = normalizeImsi(imsi);
        reloadIfChanged();
        List<Registration> registrations = new ArrayList<>(model.registrations());
        List<String> added = new ArrayList<>();
        long first = Long.parseLong(start);
        for (int i = 0; i < count; i++) {
            String next = String.format("%015d", first + i);
            if (registrations.stream().anyMatch(r -> r.imsi().equals(next))) {
                continue;
            }
            registrations.add(new Registration(next, count == 1 ? blankToNull(msisdn) : null, null, null, null));
            added.add(next);
        }
        Model updated = model.withRegistrations(registrations);
        save(updated);
        return drones.stream().filter(d -> added.contains(d.imsi())).toList();
    }

    @Override
    public DroneSubscriber register(String imsi, String msisdn) {
        List<DroneSubscriber> added = register(imsi, msisdn, 1);
        if (added.isEmpty()) {
            throw new IllegalArgumentException("Le drone " + imsi + " est déjà enregistré.");
        }
        return added.get(0);
    }

    /** Retire un drone de l'enregistrement. Il ne doit plus avoir de slice. */
    @Override
    public synchronized void unregister(String imsiOrSupi) {
        DroneSubscriber drone = require(imsiOrSupi);
        if (drone.configured()) {
            throw new IllegalArgumentException("Le drone " + drone.supi() + " a encore des slices "
                    + drone.slices().stream().map(SliceDefinition::name).toList()
                    + ". Les retirer d'abord avec slices_remove.");
        }
        List<Registration> registrations = model.registrations().stream()
                .filter(r -> !r.imsi().equals(drone.imsi()))
                .toList();
        save(model.withRegistrations(registrations).withoutAssignment(drone.imsi()));
    }

    /**
     * Remplace les slices configurées d'un drone. L'ordre suit le catalogue :
     * la première slice du catalogue présente devient la slice par défaut.
     *
     * @return le drone avec ses nouvelles slices
     */
    @Override
    public synchronized DroneSubscriber saveSlices(String imsi, List<SliceDefinition> slices) {
        DroneSubscriber drone = require(imsi);
        List<String> names = new ArrayList<>();
        for (SliceDefinition catalogSlice : model.catalog()) {
            if (slices.stream().anyMatch(s -> s.name().equals(catalogSlice.name()))) {
                names.add(catalogSlice.name());
            }
        }
        if (names.size() != slices.size()) {
            throw new IllegalArgumentException("Seules les slices du catalogue peuvent être configurées : " + catalogNames() + ".");
        }
        save(model.withAssignment(drone.imsi(), names));
        return require(drone.imsi());
    }

    private void save(Model updated) {
        List<DroneSubscriber> composed = updated.compose();  // valide tout avant d'écrire
        if (dronesFile != null) {
            try {
                write(dronesFile, updated.dronesYaml());
                write(slicesFile, updated.slicesYaml());
                dronesLoadedAt = Files.getLastModifiedTime(dronesFile);
                slicesLoadedAt = Files.getLastModifiedTime(slicesFile);
            } catch (IOException e) {
                throw new IllegalStateException("Impossible d'écrire la configuration des drones : " + e.getMessage(), e);
            }
        }
        model = updated;
        drones = composed;
        loadError = "";
    }

    private static void write(Path file, String content) throws IOException {
        Path parent = file.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path temp = Files.createTempFile(parent, "." + file.getFileName(), ".tmp");
        Files.writeString(temp, content, StandardCharsets.UTF_8);
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    // ------------------------------------------------------------------ rechargement

    private synchronized void reloadIfChanged() {
        if (dronesFile == null || !Files.isRegularFile(dronesFile)) {
            return;
        }
        FileTime dronesModified = modified(dronesFile);
        FileTime slicesModified = modified(slicesFile);
        if (dronesModified == null
                || (dronesModified.equals(dronesLoadedAt) && java.util.Objects.equals(slicesModified, slicesLoadedAt))) {
            return;
        }
        dronesLoadedAt = dronesModified;
        slicesLoadedAt = slicesModified;
        try {
            Binder dronesYaml = binder("drones", dronesFile);
            Defaults defaults = dronesYaml.bind("defaults", Defaults.class).orElse(new Defaults(null, null));
            List<Registration> registrations = dronesYaml.bind("drones", Bindable.listOf(Registration.class))
                    .orElse(List.of());
            List<SliceDefinition> catalog = List.of();
            List<Assignment> assignments = List.of();
            if (slicesModified != null) {
                Binder slicesYaml = binder("slices", slicesFile);
                catalog = slicesYaml.bind("catalog", Bindable.listOf(SliceDefinition.class)).orElse(List.of());
                assignments = slicesYaml.bind("assignments", Bindable.listOf(Assignment.class)).orElse(List.of());
            }
            Model loaded = new Model(defaults, registrations, catalog, assignments);
            List<DroneSubscriber> composed = loaded.compose();
            model = loaded;
            drones = composed;
            loadError = "";
            log.info("{} drone(s) enregistrés dans {}, {} avec des slices", composed.size(), dronesFile,
                    composed.stream().filter(DroneSubscriber::configured).count());
        } catch (IOException | RuntimeException e) {
            Throwable cause = e;
            while (cause.getCause() != null) {
                cause = cause.getCause();
            }
            loadError = cause.getMessage();
            log.warn("Configuration des drones invalide, dernière liste gardée : {}", loadError);
        }
    }

    private static Binder binder(String name, Path file) throws IOException {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader().load(name, new FileSystemResource(file));
        return new Binder(ConfigurationPropertySources.from(sources));
    }

    private static FileTime modified(Path file) {
        if (file == null || !Files.isRegularFile(file)) {
            return null;
        }
        try {
            return Files.getLastModifiedTime(file);
        } catch (IOException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ utilitaires


    private List<String> catalogNames() {
        return model.catalog().stream().map(s -> s.name() + "/" + s.dnn()).toList();
    }

    private static String normalizeImsi(String imsiOrSupi) {
        String imsi = imsiOrSupi == null ? "" : imsiOrSupi.trim();
        if (imsi.startsWith("imsi-")) {
            imsi = imsi.substring(5);
        }
        if (!imsi.matches("\\d{15}")) {
            throw new IllegalArgumentException("L'IMSI doit compter 15 chiffres : " + imsiOrSupi);
        }
        return imsi;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    // ------------------------------------------------------------------ modèle des fichiers

    /** {@code defaults} de drones.yaml. */
    public record Defaults(String k, String opc) {
    }

    /**
     * Une entrée de drones.yaml. Seul {@code imsi} est requis.
     * {@code slices} n'existe que dans l'ancien format ; il est remplacé par slices.yaml.
     */
    public record Registration(String imsi, String msisdn, String k, String opc, List<SliceDefinition> slices) {
    }

    /** Une entrée {@code assignments} de slices.yaml : les noms de slices d'un drone. */
    public record Assignment(String imsi, List<String> slices) {
    }

    private record Model(Defaults defaults, List<Registration> registrations,
                         List<SliceDefinition> catalog, List<Assignment> assignments) {

        Model {
            registrations = List.copyOf(registrations);
            // Ancien format : les slices écrites dans drones.yaml rejoignent le catalogue.
            Map<String, SliceDefinition> merged = new LinkedHashMap<>();
            catalog.forEach(s -> merged.put(s.name(), s));
            for (Registration r : registrations) {
                if (r.slices() != null) {
                    r.slices().forEach(s -> merged.putIfAbsent(s.name(), s));
                }
            }
            catalog = List.copyOf(merged.values());
            assignments = List.copyOf(assignments);
        }

        /** Drones donnés en mémoire (tests, application.yaml) : chacun garde ses slices. */
        static Model fromDrones(List<DroneSubscriber> drones) {
            List<Registration> registrations = drones.stream()
                    .map(d -> new Registration(d.imsi(), d.msisdn(), d.k(), d.opc(), d.slices()))
                    .toList();
            return new Model(new Defaults(null, null), registrations, List.of(), List.of());
        }

        List<DroneSubscriber> compose() {
            Map<String, SliceDefinition> byName = new LinkedHashMap<>();
            catalog.forEach(s -> byName.put(s.name(), s));
            Map<String, List<String>> byImsi = new LinkedHashMap<>();
            for (Assignment a : assignments) {
                byImsi.put(a.imsi(), a.slices() == null ? List.of() : a.slices());
            }
            List<DroneSubscriber> composed = new ArrayList<>();
            List<String> seen = new ArrayList<>();
            for (Registration r : registrations) {
                String imsi = r.imsi() == null ? null : r.imsi().trim();
                if (seen.contains(imsi)) {
                    throw new IllegalArgumentException("IMSI enregistré deux fois : " + imsi);
                }
                seen.add(imsi);
                List<SliceDefinition> slices;
                if (byImsi.containsKey(imsi)) {
                    slices = new ArrayList<>();
                    for (String name : byImsi.get(imsi)) {
                        SliceDefinition slice = byName.get(name);
                        if (slice == null) {
                            throw new IllegalArgumentException("Slice « " + name + " » du drone " + imsi
                                    + " absente du catalogue de slices.yaml");
                        }
                        slices.add(slice);
                    }
                } else {
                    slices = r.slices() == null ? List.of() : r.slices();
                }
                composed.add(new DroneSubscriber(imsi, msisdn(r, imsi), key(r.k(), defaults.k(), DEFAULT_K),
                        key(r.opc(), defaults.opc(), DEFAULT_OPC), slices));
            }
            return List.copyOf(composed);
        }

        Model withRegistrations(List<Registration> updated) {
            return migrated(updated, assignments);
        }

        Model withAssignment(String imsi, List<String> names) {
            List<Assignment> updated = new ArrayList<>(currentAssignments());
            updated.removeIf(a -> a.imsi().equals(imsi));
            if (!names.isEmpty()) {
                updated.add(new Assignment(imsi, List.copyOf(names)));
            }
            return migrated(registrations, updated);
        }

        Model withoutAssignment(String imsi) {
            List<Assignment> updated = new ArrayList<>(currentAssignments());
            updated.removeIf(a -> a.imsi().equals(imsi));
            return migrated(registrations, updated);
        }

        /** Les affectations, y compris celles de l'ancien format qui sont encore dans drones.yaml. */
        private List<Assignment> currentAssignments() {
            List<Assignment> all = new ArrayList<>(assignments);
            for (Registration r : registrations) {
                boolean assigned = assignments.stream().anyMatch(a -> a.imsi().equals(r.imsi()));
                if (!assigned && r.slices() != null && !r.slices().isEmpty()) {
                    all.add(new Assignment(r.imsi(), r.slices().stream().map(SliceDefinition::name).toList()));
                }
            }
            return all;
        }

        /** Nouveau modèle sans slices dans drones.yaml : elles passent toutes dans slices.yaml. */
        private Model migrated(List<Registration> updatedRegistrations, List<Assignment> updatedAssignments) {
            List<Assignment> keep = new ArrayList<>(updatedAssignments);
            for (Registration r : updatedRegistrations) {
                boolean assigned = keep.stream().anyMatch(a -> a.imsi().equals(r.imsi()));
                if (!assigned && r.slices() != null && !r.slices().isEmpty()) {
                    keep.add(new Assignment(r.imsi(), r.slices().stream().map(SliceDefinition::name).toList()));
                }
            }
            // Des clés égales aux valeurs par défaut n'ont pas besoin d'être répétées.
            String defaultK = key(defaults.k(), null, DEFAULT_K);
            String defaultOpc = key(defaults.opc(), null, DEFAULT_OPC);
            List<Registration> identities = updatedRegistrations.stream()
                    .map(r -> new Registration(r.imsi(), r.msisdn(),
                            defaultK.equalsIgnoreCase(String.valueOf(r.k())) ? null : r.k(),
                            defaultOpc.equalsIgnoreCase(String.valueOf(r.opc())) ? null : r.opc(),
                            null))
                    .toList();
            List<String> registered = identities.stream().map(Registration::imsi).toList();
            keep.removeIf(a -> !registered.contains(a.imsi()));
            return new Model(defaults, identities, catalog, keep);
        }

        String dronesYaml() {
            StringBuilder out = new StringBuilder("""
                    # Drones enregistrés : l'identité seulement. Les slices sont dans slices.yaml.
                    # Relu automatiquement à chaque modification : ni recompilation ni redémarrage.
                    # Un drone sans k/opc prend les valeurs de defaults ; sans msisdn, « 0900 » suivi
                    # des six derniers chiffres de l'IMSI. Ajouter un drone : drones_register, ou une
                    # ligne « - imsi: "…" » ci-dessous.
                    defaults:
                    """);
            out.append("  k: ").append(q(key(defaults.k(), null, DEFAULT_K))).append('\n');
            out.append("  opc: ").append(q(key(defaults.opc(), null, DEFAULT_OPC))).append('\n');
            out.append(registrations.isEmpty() ? "drones: []\n" : "drones:\n");
            for (Registration r : registrations) {
                out.append("  - imsi: ").append(q(r.imsi())).append('\n');
                if (r.msisdn() != null) {
                    out.append("    msisdn: ").append(q(r.msisdn())).append('\n');
                }
                if (r.k() != null) {
                    out.append("    k: ").append(q(r.k())).append('\n');
                }
                if (r.opc() != null) {
                    out.append("    opc: ").append(q(r.opc())).append('\n');
                }
            }
            return out.toString();
        }

        String slicesYaml() {
            StringBuilder out = new StringBuilder("""
                    # Configuration des slices.
                    # catalog : chaque slice offerte, définie une seule fois. Elle doit aussi être
                    #   déclarée dans docker/open5gs/config (AMF, NSSF, SMF, UPF).
                    # assignments : les slices de chaque drone enregistré, choisies dans le catalogue.
                    #   L'ordre du catalogue décide de la slice par défaut. Ajouter une slice : slices_add.
                    """);
            out.append(catalog.isEmpty() ? "catalog: []\n" : "catalog:\n");
            for (SliceDefinition s : catalog) {
                out.append("  - { name: ").append(s.name())
                        .append(", sst: ").append(s.sst())
                        .append(", sd: ").append(q(s.sd()))
                        .append(", dnn: ").append(s.dnn())
                        .append(", five-qi: ").append(s.fiveQi())
                        .append(", arp-priority: ").append(s.arpPriority())
                        .append(", uplink: ").append(q(s.uplink()))
                        .append(", downlink: ").append(q(s.downlink()))
                        .append(" }\n");
            }
            out.append(assignments.isEmpty() ? "assignments: []\n" : "assignments:\n");
            for (Assignment a : assignments) {
                out.append("  - { imsi: ").append(q(a.imsi())).append(", slices: [")
                        .append(String.join(", ", a.slices())).append("] }\n");
            }
            return out.toString();
        }

        private static String msisdn(Registration r, String imsi) {
            if (r.msisdn() != null && !r.msisdn().isBlank()) {
                return r.msisdn().trim();
            }
            if (imsi == null || imsi.length() < 6) {
                return null;  // DroneSubscriber signale l'IMSI invalide
            }
            return "0900" + imsi.substring(imsi.length() - 6);
        }

        private static String key(String own, String fallback, String builtIn) {
            if (own != null && !own.isBlank()) {
                return own.trim();
            }
            if (fallback != null && !fallback.isBlank()) {
                return fallback.trim();
            }
            return builtIn;
        }

        private static String q(String value) {
            return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
        }
    }

}
