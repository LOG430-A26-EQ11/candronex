package com.candronex.slices.adapter.config;

import com.candronex.slices.CanDroneXProperties;
import com.candronex.slices.domain.DroneSubscriber;
import com.candronex.slices.domain.SliceDefinition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class YamlDroneRepositoryTest {

    private static final String SLICES = """
                slices:
                  - { name: commande-controle, sst: 2, sd: "000001", dnn: dronecmd, five-qi: 80, arp-priority: 1, uplink: "10 Mbps", downlink: "10 Mbps" }
                  - { name: imagerie, sst: 1, sd: "000002", dnn: droneimg, five-qi: 9, arp-priority: 8, uplink: "50 Mbps", downlink: "200 Mbps" }
            """;

    @TempDir
    Path dir;

    @Test
    void litLesDronesDuFichierExterne() throws IOException {
        Path file = write("drones.yaml", drones("208930000000101"), 1);

        YamlDroneRepository catalog = new YamlDroneRepository(properties(file));

        assertThat(catalog.all()).extracting(DroneSubscriber::imsi).containsExactly("208930000000101");
        assertThat(catalog.require("208930000000101").slices()).extracting("fiveQi").containsExactly(80, 9);
    }

    @Test
    void voitUnDroneAjouteSansRedemarrer() throws IOException {
        Path file = write("drones.yaml", drones("208930000000101"), 1);
        YamlDroneRepository catalog = new YamlDroneRepository(properties(file));

        write("drones.yaml", drones("208930000000101", "208930000000104"), 2);

        assertThat(catalog.size()).isEqualTo(2);
        assertThat(catalog.require("imsi-208930000000104").msisdn()).isEqualTo("0900000104");
    }

    @Test
    void unFichierInvalideGardeLaDerniereListeEtLeSignale() throws IOException {
        Path file = write("drones.yaml", drones("208930000000101"), 1);
        YamlDroneRepository catalog = new YamlDroneRepository(properties(file));

        write("drones.yaml", drones("2089300000001"), 2);

        assertThat(catalog.all()).extracting(DroneSubscriber::imsi).containsExactly("208930000000101");
        assertThatThrownBy(() -> catalog.require("208930000000104"))
                .hasMessageContaining("invalide")
                .hasMessageContaining("15 chiffres");
    }

    @Test
    void sansFichierGardeLesDronesDeLaConfiguration() {
        DroneSubscriber inline = new YamlDroneRepository(properties(write("drones.yaml", drones("208930000000101"), 1)))
                .require("208930000000101");
        CanDroneXProperties cfg = new CanDroneXProperties(null, null, null, List.of(inline),
                dir.resolve("absent.yaml").toString());

        assertThat(new YamlDroneRepository(cfg).all()).containsExactly(inline);
    }

    @Test
    void unDroneEnregistreNAPasDeSliceTantQuOnNEnAjoutePas() {
        Path drones = write("drones.yaml", """
                drones:
                  - imsi: "208930000000102"
                """, 1);
        write("slices.yaml", "catalog:\n" + SLICES.replace("    slices:", "").replace("      - {", "  - {"), 1);
        YamlDroneRepository catalog = new YamlDroneRepository(properties(drones));

        DroneSubscriber drone = catalog.require("208930000000102");

        assertThat(drone.configured()).isFalse();
        assertThat(drone.msisdn()).isEqualTo("0900000102");
        assertThat(drone.k()).isEqualTo("8baf473f2f8fd09487cccbd7097c6862");
        assertThat(catalog.sliceCatalog()).extracting("name").containsExactly("commande-controle", "imagerie");
        assertThat(catalog.require("208930000000102").slices()).isEmpty();
    }

    @Test
    void ajouteUneSliceALaFoisDansLOrdreDuCatalogue() throws IOException {
        Path drones = write("drones.yaml", drones("208930000000101"), 1);
        YamlDroneRepository catalog = new YamlDroneRepository(properties(drones));
        catalog.register("208930000000102", null, 1);

        SliceDefinition c2 = catalog.sliceCatalog().get(0);
        SliceDefinition image = catalog.sliceCatalog().get(1);
        catalog.saveSlices("208930000000102", List.of(image));
        DroneSubscriber drone = catalog.saveSlices("208930000000102", List.of(image, c2));

        assertThat(drone.slices()).extracting("name").containsExactly("commande-controle", "imagerie");
        assertThat(Files.readString(dir.resolve("drones.yaml"))).doesNotContain("five-qi");
        assertThat(Files.readString(dir.resolve("slices.yaml")))
                .contains("imsi: \"208930000000102\", slices: [commande-controle, imagerie]")
                .contains("imsi: \"208930000000101\", slices: [commande-controle, imagerie]");
        assertThat(new YamlDroneRepository(properties(drones)).require("208930000000101").slices()).hasSize(2);
    }

    @Test
    void refuseDeDesenregistrerUnDroneQuiADesSlices() {
        YamlDroneRepository catalog = new YamlDroneRepository(properties(write("drones.yaml", drones("208930000000101"), 1)));

        assertThatThrownBy(() -> catalog.unregister("208930000000101"))
                .hasMessageContaining("slices_remove");
    }

    private CanDroneXProperties properties(Path file) {
        return new CanDroneXProperties(null, null, null, List.of(), file.toString());
    }

    private static String drones(String... imsis) {
        StringBuilder yaml = new StringBuilder("drones:\n");
        for (String imsi : imsis) {
            yaml.append("""
                      - imsi: "%s"
                        msisdn: "09%s"
                        k: "8baf473f2f8fd09487cccbd7097c6862"
                        opc: "8e27b6af0e692e750f32667a3b14605d"
                    """.formatted(imsi, imsi.substring(7)));
            yaml.append(SLICES);
        }
        return yaml.toString();
    }

    /** La date est fixée à la main : deux écritures dans la même seconde auraient la même date. */
    private Path write(String name, String content, int version) {
        try {
            Path file = dir.resolve(name);
            Files.writeString(file, content);
            Files.setLastModifiedTime(file, FileTime.from(Instant.parse("2026-01-01T00:00:00Z").plusSeconds(version)));
            return file;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
