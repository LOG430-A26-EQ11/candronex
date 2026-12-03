package com.candronex.slices.api;

import com.candronex.slices.CanDroneXProperties;
import com.candronex.slices.adapter.open5gs.Open5GsProperties;
import com.candronex.slices.application.DroneOperations;
import com.candronex.slices.domain.DroneSubscriber;
import com.candronex.slices.domain.SliceDefinition;
import com.candronex.slices.domain.SliceSession;
import com.candronex.slices.adapter.config.YamlDroneRepository;
import com.candronex.slices.port.EventPort;
import com.candronex.slices.port.NetworkPort;
import com.candronex.slices.port.RadioPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** API /drone et /slice, avec un réseau et un simulateur en mémoire. */
class DroneSliceApiTest {

    private static final MediaType MERGE_PATCH = MediaType.parseMediaType("application/merge-patch+json");
    private static final SliceDefinition C2 =
            new SliceDefinition("commande-controle", 2, "000001", "dronecmd", 80, 1, "10 Mbps", "10 Mbps");
    private static final SliceDefinition IMAGE =
            new SliceDefinition("imagerie", 1, "000002", "droneimg", 9, 8, "50 Mbps", "200 Mbps");
    private static final DroneSubscriber CONFIGURED = new DroneSubscriber("208930000000101", "0900000101",
            "8baf473f2f8fd09487cccbd7097c6862", "8e27b6af0e692e750f32667a3b14605d", List.of(C2, IMAGE));

    private final List<String> calls = new ArrayList<>();
    private final Map<String, List<String>> subscribed = new HashMap<>();
    private final Set<String> powered = new HashSet<>();
    private MockMvc http;

    @BeforeEach
    void routes() {
        YamlDroneRepository catalog = new YamlDroneRepository(new CanDroneXProperties(null, null, null, List.of(CONFIGURED)));
        Open5GsProperties plmn = new Open5GsProperties("http://open5gs:9999", "admin", "1423", "20893");
        NetworkPort network = network();
        RadioPort radio = radio();
        DroneOperations operations = new DroneOperations(catalog, network, radio, absentProbe(), plmn);
        http = MockMvcBuilders.standaloneSetup(
                        new DroneApiController(operations),
                        new SliceApiController(operations),
                        new CatalogEventApiController(operations))
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
    }

    @Test
    void enregistrePuisCreeUneSliceALaFois() throws Exception {
        http.perform(post("/drone").contentType(MediaType.APPLICATION_JSON).content("{\"imsi\":\"208930000000150\"}"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/drone/208930000000150"))
                .andExpect(jsonPath("$.slice").isEmpty());
        assertThat(calls).isEmpty();

        http.perform(post("/slice").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"drone\":\"208930000000150\",\"sliceSpecification\":\"imagerie\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("inactive"))
                .andExpect(jsonPath("$.sliceSpecification").value("imagerie"));
        http.perform(post("/slice").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"drone\":\"208930000000150\",\"sliceSpecification\":\"dronecmd\"}"))
                .andExpect(status().isCreated());

        assertThat(calls).containsExactly("provision:208930000000150:[imagerie]",
                "provision:208930000000150:[commande-controle, imagerie]");
        http.perform(post("/slice").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"drone\":\"208930000000150\",\"sliceSpecification\":\"imagerie\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void refuseLesErreursDeClient() throws Exception {
        http.perform(post("/drone").contentType(MediaType.APPLICATION_JSON).content("{\"imsi\":\"208930000000101\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").exists());
        http.perform(get("/drone/208930000000999")).andExpect(status().isNotFound());
        http.perform(post("/slice").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"drone\":\"208930000000101\",\"sliceSpecification\":\"video-4k\"}"))
                .andExpect(status().isBadRequest());
        http.perform(patch("/drone/208930000000101").contentType(MediaType.APPLICATION_JSON).content("{\"power\":\"on\"}"))
                .andExpect(status().isUnsupportedMediaType());
        http.perform(patch("/drone/208930000000101").contentType(MERGE_PATCH).content("{\"power\":\"on\",\"msisdn\":\"1\"}"))
                .andExpect(status().isBadRequest());
        http.perform(delete("/drone/208930000000101")).andExpect(status().isConflict());
        assertThat(calls).isEmpty();
    }

    @Test
    void allumeEteintEtLitLesSlicesActives() throws Exception {
        subscribed.put("208930000000101", List.of("01000002", "02000001"));

        http.perform(patch("/drone/208930000000101").contentType(MERGE_PATCH).content("{\"power\":\"on\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.power").value("on"));
        http.perform(get("/slice").param("state", "active").param("drone", "208930000000101"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "2"))
                .andExpect(jsonPath("$[0].address").exists());

        http.perform(patch("/drone/208930000000101").contentType(MERGE_PATCH).content("{\"power\":\"off\"}"))
                .andExpect(status().isAccepted());
        assertThat(calls).containsExactly("start:208930000000101", "release:208930000000101");
    }

    @Test
    void nAllumePasUnDroneSansSlice() throws Exception {
        http.perform(post("/drone").contentType(MediaType.APPLICATION_JSON).content("{\"imsi\":\"208930000000151\"}"))
                .andExpect(status().isCreated());

        http.perform(patch("/drone/208930000000151").contentType(MERGE_PATCH).content("{\"power\":\"on\"}"))
                .andExpect(status().isConflict());
        http.perform(delete("/drone/208930000000151")).andExpect(status().isNoContent());
    }

    @Test
    void laSondeAbsenteRepond503() throws Exception {
        http.perform(get("/event")).andExpect(status().isServiceUnavailable());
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
                boolean on = powered.contains(drone.imsi());
                return drone.slices().stream()
                        .map(s -> new SliceSession(s.name(), s.dnn(), on, on ? "10.45.0.9" : null))
                        .toList();
            }


            @Override
            public void addSession(DroneSubscriber drone, SliceDefinition slice) {
            }

            @Override
            public void release(DroneSubscriber drone) {
                calls.add("release:" + drone.imsi());
                powered.remove(drone.imsi());
            }

            @Override
            public boolean start(DroneSubscriber drone, List<DroneSubscriber> fleet, String plmnId) {
                calls.add("start:" + drone.imsi());
                return powered.add(drone.imsi());
            }

            @Override
            public boolean powered(DroneSubscriber drone) {
                return powered.contains(drone.imsi());
            }

            @Override
            public void closeSession(DroneSubscriber drone, SliceDefinition slice) {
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
