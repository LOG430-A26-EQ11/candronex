package com.candronex.slices.adapter.open5gs;

import com.candronex.slices.domain.DroneSubscriber;
import com.candronex.slices.domain.SliceDefinition;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class Open5GsSubscriberMapperTest {

    private static final SliceDefinition C2 =
            new SliceDefinition("commande-controle", 2, "000001", "dronecmd", 80, 1, "10 Mbps", "10 Mbps");
    private static final SliceDefinition IMG =
            new SliceDefinition("imagerie", 1, "000002", "droneimg", 9, 8, "50 Mbps", "200 Mbps");
    private static final DroneSubscriber DRONE = new DroneSubscriber(
            "208930000000101", "0900000101",
            "8baf473f2f8fd09487cccbd7097c6862", "8e27b6af0e692e750f32667a3b14605d",
            List.of(C2, IMG));

    @Test
    @SuppressWarnings("unchecked")
    void laPremiereSliceEstLaSliceParDefaut() {
        Map<String, Object> doc = Open5GsSubscriberMapper.toDocument(DRONE, List.of(C2, IMG));

        assertThat(doc.get("imsi")).isEqualTo("208930000000101");
        List<Map<String, Object>> slices = (List<Map<String, Object>>) doc.get("slice");
        assertThat(slices).hasSize(2);
        assertThat(slices.get(0).get("default_indicator")).isEqualTo(true);
        assertThat(slices.get(0).get("sst")).isEqualTo(2);
        assertThat(slices.get(0).get("sd")).isEqualTo("000001");
        List<Map<String, Object>> sessions = (List<Map<String, Object>>) slices.get(0).get("session");
        assertThat(sessions.get(0).get("name")).isEqualTo("dronecmd");
        assertThat(((Map<String, Object>) sessions.get(0).get("qos")).get("index")).isEqualTo(80);
        assertThat(((Map<String, Object>) ((Map<String, Object>) sessions.get(0).get("ambr")).get("downlink")))
                .containsEntry("value", 10)
                .containsEntry("unit", 2);

        assertThat(slices.get(1).get("default_indicator")).isEqualTo(false);
        assertThat(Open5GsSubscriberMapper.snssaiKey(slices.get(0))).isEqualTo("02000001");
        assertThat(Open5GsSubscriberMapper.snssaiKey(slices.get(1))).isEqualTo("01000002");
    }
}
