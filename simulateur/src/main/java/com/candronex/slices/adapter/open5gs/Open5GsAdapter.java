package com.candronex.slices.adapter.open5gs;

import com.candronex.slices.domain.DroneSubscriber;
import com.candronex.slices.domain.SliceDefinition;
import com.candronex.slices.port.NetworkPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Adaptateur sortant vers Open5GS : un document Subscriber par drone.
 */
@Component
public class Open5GsAdapter implements NetworkPort {

    private static final Logger log = LoggerFactory.getLogger(Open5GsAdapter.class);

    private final Open5GsWebUiClient webUi;

    public Open5GsAdapter(Open5GsWebUiClient webUi) {
        this.webUi = webUi;
    }

    @Override
    public void provision(DroneSubscriber drone, List<SliceDefinition> slices) {
        Map<String, Object> document = Open5GsSubscriberMapper.toDocument(drone, slices);
        Map<String, Object> existing = webUi.findByImsi(drone.imsi());
        if (existing == null) {
            webUi.createSubscriber(document);
            log.info("Abonné {} créé dans Open5GS avec {} slice(s)", drone.supi(), slices.size());
        } else {
            webUi.replaceSubscriber(drone.imsi(), document);
            log.info("Abonné {} existant dans Open5GS : profil remplacé avec {} slice(s)", drone.supi(), slices.size());
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<String> subscribedSlices(DroneSubscriber drone) {
        Map<String, Object> document = webUi.findByImsi(drone.imsi());
        if (document == null || !(document.get("slice") instanceof List<?> slices)) {
            return List.of();
        }
        return slices.stream()
                .filter(Map.class::isInstance)
                .map(s -> Open5GsSubscriberMapper.snssaiKey((Map<String, Object>) s))
                .sorted()
                .toList();
    }

    @Override
    public void deprovision(DroneSubscriber drone) {
        Map<String, Object> existing = webUi.findByImsi(drone.imsi());
        if (existing == null) {
            log.info("Abonné {} déjà absent d'Open5GS", drone.supi());
            return;
        }
        webUi.deleteSubscriber(drone.imsi());
        log.info("Abonné {} supprimé d'Open5GS", drone.supi());
    }
}
