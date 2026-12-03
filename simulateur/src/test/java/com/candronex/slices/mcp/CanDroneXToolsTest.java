package com.candronex.slices.mcp;

import com.candronex.slices.CanDroneXProperties;
import com.candronex.slices.adapter.open5gs.Open5GsProperties;
import com.candronex.slices.application.DroneOperations;
import com.candronex.slices.application.OperationException;
import com.candronex.slices.domain.DroneSubscriber;
import com.candronex.slices.domain.SliceDefinition;
import com.candronex.slices.domain.SliceSession;
import com.candronex.slices.adapter.config.YamlDroneRepository;
import com.candronex.slices.port.EventPort;
import com.candronex.slices.port.NetworkPort;
import com.candronex.slices.port.RadioPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Les outils MCP sur le service unique, avec un réseau et un simulateur en mémoire. */
class CanDroneXToolsTest {

    private static final SliceDefinition C2 =
            new SliceDefinition("commande-controle", 2, "000001", "dronecmd", 80, 1, "10 Mbps", "10 Mbps");
    private static final SliceDefinition IMAGE =
            new SliceDefinition("imagerie", 1, "000002", "droneimg", 9, 8, "50 Mbps", "200 Mbps");
    private static final DroneSubscriber CONFIGURED = new DroneSubscriber("208930000000101", "0900000101",
            "8baf473f2f8fd09487cccbd7097c6862", "8e27b6af0e692e750f32667a3b14605d", List.of(C2, IMAGE));

    private final List<String> calls = new ArrayList<>();
    private final Map<String, List<String>> subscribed = new HashMap<>();
    private final Map<String, Set<String>> sessions = new HashMap<>();
    private CanDroneXTools tools;

    @BeforeEach
    void tools() {
        YamlDroneRepository catalog = new YamlDroneRepository(new CanDroneXProperties(null, null, null, List.of(CONFIGURED)));
        Open5GsProperties plmn = new Open5GsProperties("http://open5gs:9999", "admin", "1423", "20893");
        tools = new CanDroneXTools(new DroneOperations(catalog, network(), radio(), absentProbe(), plmn), new ObjectMapper());
    }

    @Test
    void exposeExactementLesOperationsDuCycleDeVie() {
        ToolCallback[] callbacks = MethodToolCallbackProvider.builder().toolObjects(tools).build().getToolCallbacks();

        assertThat(callbacks).extracting(tool -> tool.getToolDefinition().name()).containsExactlyInAnyOrder(
                "drones_register", "drones_list", "drones_get", "slices_add", "ueransim_start_drone",
                "slices_list_active", "slices_get", "events_list_recent", "ueransim_replace_sessions",
                "ueransim_release_drone", "slices_remove", "drones_unregister", "slices_list_catalog");
    }

    @Test
    void parcourtLeCycleDeVieComplet() {
        tools.dronesRegister("208930000000150", null, true, null);
        tools.slicesAdd("208930000000150", "commande-controle", true, null);
        tools.slicesAdd("208930000000150", "droneimg", true, null);
        assertThat(tools.ueransimStartDrone("208930000000150", true, null)).contains("allumé");

        assertThat(tools.slicesListActive(null, "208930000000150", null, null, null, "json"))
                .contains("\"state\" : \"active\"").contains("commande-controle").contains("imagerie");
        assertThat(tools.ueransimReplaceSessions(null, "208930000000150", "imagerie", "inactive", true, null))
                .contains("Fermeture");
        assertThatThrownBy(() -> tools.slicesRemove(null, "208930000000150", "commande-controle", true, null))
                .isInstanceOf(OperationException.class).hasMessageContaining("session ouverte");

        tools.ueransimReleaseDrone("208930000000150", true, null);
        tools.slicesRemove(null, "208930000000150", "imagerie", true, null);
        tools.slicesRemove(null, "208930000000150", "dronecmd", true, null);
        tools.dronesUnregister("208930000000150", true, null);

        assertThat(calls).containsExactly(
                "provision:208930000000150:[commande-controle]",
                "provision:208930000000150:[commande-controle, imagerie]",
                "start:208930000000150",
                "close:208930000000150:droneimg",
                "release:208930000000150",
                "provision:208930000000150:[commande-controle]",
                "delete:208930000000150");
    }

    @Test
    void refuseSansConfirmationEtExpliqueLesRefus() {
        assertThatThrownBy(() -> tools.dronesRegister("208930000000150", null, false, null))
                .hasMessageContaining("confirm=true");
        assertThatThrownBy(() -> tools.dronesRegister("208930000000101", null, true, null))
                .isInstanceOf(OperationException.class).hasMessageContaining("déjà enregistré");
        tools.dronesRegister("208930000000151", null, true, null);
        assertThatThrownBy(() -> tools.ueransimStartDrone("208930000000151", true, null))
                .isInstanceOf(OperationException.class).hasMessageContaining("aucune slice");
        assertThatThrownBy(() -> tools.slicesAdd("208930000000151", "video-4k", true, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("absente du catalogue");
        assertThat(calls).isEmpty();
    }

    private NetworkPort network() {
        return new NetworkPort() {
            @Override
            public void provision(DroneSubscriber drone, List<SliceDefinition> slices) {
                calls.add("provision:" + drone.imsi() + ":" + slices.stream().map(SliceDefinition::name).toList());
                subscribed.put(drone.imsi(), slices.stream().map(SliceDefinition::snssaiKey).toList());
            }

            @Override
            public List<String> subscribedSlices(DroneSubscriber drone) {
                return subscribed.getOrDefault(drone.imsi(), List.of());
            }

            @Override
            public void deprovision(DroneSubscriber drone) {
                calls.add("delete:" + drone.imsi());
                subscribed.remove(drone.imsi());
            }
        };
    }

    private RadioPort radio() {
        return new RadioPort() {

            @Override
            public List<SliceSession> activeSlices(DroneSubscriber drone) {
                Set<String> open = sessions.getOrDefault(drone.imsi(), Set.of());
                return drone.slices().stream()
                        .map(s -> new SliceSession(s.name(), s.dnn(), open.contains(s.dnn()),
                                open.contains(s.dnn()) ? "10.45.0.9" : null))
                        .toList();
            }


            @Override
            public void addSession(DroneSubscriber drone, SliceDefinition slice) {
                sessions.get(drone.imsi()).add(slice.dnn());
            }

            @Override
            public void release(DroneSubscriber drone) {
                calls.add("release:" + drone.imsi());
                sessions.remove(drone.imsi());
            }

            @Override
            public boolean start(DroneSubscriber drone, List<DroneSubscriber> fleet, String plmnId) {
                calls.add("start:" + drone.imsi());
                sessions.put(drone.imsi(), new HashSet<>(drone.slices().stream().map(SliceDefinition::dnn).toList()));
                return true;
            }

            @Override
            public boolean powered(DroneSubscriber drone) {
                return sessions.containsKey(drone.imsi());
            }

            @Override
            public void closeSession(DroneSubscriber drone, SliceDefinition slice) {
                calls.add("close:" + drone.imsi() + ":" + slice.dnn());
                sessions.get(drone.imsi()).remove(slice.dnn());
            }
        };
    }

    /** La sonde n'est pas démarrée. */
    private static EventPort absentProbe() {
        return (supi, limit) -> {
            throw new EventPort.UnavailableException("La sonde de sessions n'est pas joignable.");
        };
    }
}
