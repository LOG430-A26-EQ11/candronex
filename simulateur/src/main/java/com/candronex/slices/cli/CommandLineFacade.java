package com.candronex.slices.cli;

import com.candronex.slices.CanDroneXProperties;
import com.candronex.slices.application.DroneOperations;
import com.candronex.slices.application.OperationException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.ExitCodeGenerator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Façade en ligne de commande sur {@link DroneOperations} : une opération par lancement, désignée par le
 * nom de l'outil MCP correspondant ({@code CANDRONEX_ACTION}). Le résultat est le même JSON qu'en MCP et en REST.
 * <pre>
 *   CANDRONEX_ACTION=slices_add CANDRONEX_IMSI=208930000000102 CANDRONEX_SLICE=imagerie mvn spring-boot:run
 * </pre>
 * Code de sortie : 0 si l'opération réussit, 2 si elle est refusée.
 */
@Component
@Profile("!mcp & !api")
@ConditionalOnProperty(prefix = "spring.ai.mcp.server", name = "enabled", havingValue = "false", matchIfMissing = true)
public class CommandLineFacade implements CommandLineRunner, ExitCodeGenerator {

    private final DroneOperations operations;
    private final CanDroneXProperties cfg;
    private final ObjectMapper json;
    private int exitCode;

    public CommandLineFacade(DroneOperations operations, CanDroneXProperties cfg, ObjectMapper json) {
        this.operations = operations;
        this.cfg = cfg;
        this.json = json;
    }

    @Override
    public void run(String... args) throws Exception {
        try {
            Object result = execute(cfg.action(), blankToNull(cfg.imsi()), blankToNull(cfg.slice()), blankToNull(cfg.state()));
            System.out.println(json.writerWithDefaultPrettyPrinter().writeValueAsString(result));
        } catch (IllegalArgumentException | OperationException refused) {
            System.err.println("Refusé : " + refused.getMessage());
            exitCode = 2;
        }
    }

    /** Les mêmes opérations que les outils MCP, sous les mêmes noms. */
    Object execute(String action, String imsi, String slice, String state) {
        return switch (action) {
            case "drones_register" -> operations.registerDrone(require(imsi, "CANDRONEX_IMSI"), null);
            case "drones_list" -> operations.listDrones(null, 100).items();
            case "drones_get" -> operations.getDrone(require(imsi, "CANDRONEX_IMSI"));
            case "slices_add" -> operations.createSlice(require(imsi, "CANDRONEX_IMSI"), require(slice, "CANDRONEX_SLICE"));
            case "ueransim_start_drone" -> operations.setPower(require(imsi, "CANDRONEX_IMSI"), "on").view();
            case "slices_list_active" -> operations.listSlices(state == null ? "active" : state.equals("all") ? null : state,
                    imsi, slice, null, 100).items();
            case "slices_get" -> operations.getSlice(sliceRef(imsi, slice));
            case "events_list_recent" -> operations.events(imsi, 20);
            case "ueransim_replace_sessions" -> operations.setSliceState(sliceRef(imsi, slice),
                    require(state, "CANDRONEX_STATE (active ou inactive)")).view();
            case "ueransim_release_drone" -> operations.setPower(require(imsi, "CANDRONEX_IMSI"), "off").view();
            case "slices_remove" -> {
                DroneOperations.SliceRef ref = sliceRef(imsi, slice);
                operations.deleteSlice(ref);
                yield Map.of("id", ref.id(), "deleted", true);
            }
            case "drones_unregister" -> {
                operations.unregisterDrone(require(imsi, "CANDRONEX_IMSI"));
                yield Map.of("id", imsi, "unregistered", true);
            }
            case "slices_list_catalog" -> operations.catalog(null, 100).items();
            default -> throw new IllegalArgumentException("CANDRONEX_ACTION inconnue : " + action
                    + ". Valeurs : les noms des outils MCP (drones_register, slices_add, ueransim_start_drone, "
                    + "slices_list_active, events_list_recent, ueransim_replace_sessions, ueransim_release_drone, "
                    + "slices_remove, drones_unregister, drones_list, drones_get, slices_get, slices_list_catalog).");
        };
    }

    @Override
    public int getExitCode() {
        return exitCode;
    }

    private DroneOperations.SliceRef sliceRef(String imsi, String slice) {
        return operations.slice(require(imsi, "CANDRONEX_IMSI"), require(slice, "CANDRONEX_SLICE"));
    }

    private static String require(String value, String variable) {
        if (value == null) {
            throw new IllegalArgumentException(variable + " est requis pour cette opération.");
        }
        return value;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
