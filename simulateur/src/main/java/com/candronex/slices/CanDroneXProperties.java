package com.candronex.slices;

import com.candronex.slices.domain.DroneSubscriber;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.validation.annotation.Validated;

import java.util.List;

/**
 * Configuration des drones, et l'opération que la ligne de commande exécute (voir application.yaml).
 *
 * @param action opération à exécuter en ligne de commande : le nom d'un outil MCP, {@code drones_list} par défaut
 * @param slice  spécification de slice (nom ou DNN) visée par l'opération ({@code CANDRONEX_SLICE})
 * @param imsi   drone visé par l'opération ({@code CANDRONEX_IMSI})
 * @param drones     drones déclarés directement ici ; ignorés quand {@code dronesFile} existe
 * @param dronesFile fichier YAML externe des drones ({@code CANDRONEX_DRONES_FILE}), relu à chaque modification
 * @param slicesFile catalogue des slices et slices de chaque drone ({@code CANDRONEX_SLICES_FILE})
 * @param state      état visé : active ou inactive ({@code CANDRONEX_STATE})
 */
@Validated
@ConfigurationProperties(prefix = "candronex")
public record CanDroneXProperties(
        String action,
        String slice,
        String imsi,
        List<@NotNull @Valid DroneSubscriber> drones,
        String dronesFile,
        String slicesFile,
        String state) {

    /** Drones donnés en mémoire, sans fichier externe. */
    public CanDroneXProperties(String action, String slice, String imsi, List<DroneSubscriber> drones) {
        this(action, slice, imsi, drones, null, null, null);
    }

    /** Drones lus dans un fichier ; le catalogue des slices est {@code slices.yaml} à côté de lui. */
    public CanDroneXProperties(String action, String slice, String imsi, List<DroneSubscriber> drones,
                               String dronesFile) {
        this(action, slice, imsi, drones, dronesFile, null, null);
    }

    @ConstructorBinding
    public CanDroneXProperties {
        if (drones == null) {
            drones = List.of();
        }
        if (dronesFile == null) {
            dronesFile = "";
        }
        if (slicesFile == null) {
            slicesFile = "";
        }
        if (action == null || action.isBlank()) {
            action = "drones_list";
        }
        if (state == null) {
            state = "";
        }
        if (slice == null) {
            slice = "";
        }
        if (imsi == null) {
            imsi = "";
        }
    }
}
