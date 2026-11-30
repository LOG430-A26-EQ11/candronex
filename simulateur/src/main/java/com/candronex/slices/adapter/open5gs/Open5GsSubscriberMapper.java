package com.candronex.slices.adapter.open5gs;

import com.candronex.slices.domain.DroneSubscriber;
import com.candronex.slices.domain.SliceDefinition;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Traduction domaine → document Subscriber de la WebUI Open5GS.
 * Une slice du domaine devient une entrée {@code slice} avec une session DNN.
 */
public final class Open5GsSubscriberMapper {

    private static final int PREEMPT_CAP_DISABLED = 1;
    private static final int PREEMPT_VULN_NOT_PREEMPTABLE = 1;
    private static final int PDU_TYPE_IPV4 = 1;

    private Open5GsSubscriberMapper() {
    }

    public static Map<String, Object> toDocument(DroneSubscriber drone, List<SliceDefinition> slices) {
        if (slices == null || slices.isEmpty()) {
            throw new IllegalArgumentException("Au moins une slice est requise");
        }
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("imsi", drone.imsi());
        doc.put("msisdn", List.of(drone.msisdn()));
        doc.put("security", Map.of(
                "k", drone.k(),
                "opc", drone.opc(),
                "amf", "8000"));
        doc.put("ambr", Map.of(
                "uplink", bitrate("1 Gbps"),
                "downlink", bitrate("1 Gbps")));
        doc.put("subscriber_status", 0);
        doc.put("slice", slices.stream().map(s -> slice(s, s == slices.get(0))).toList());
        return doc;
    }

    /** Clé comparable à {@link SliceDefinition#snssaiKey()} à partir d'une entrée renvoyée par Open5GS. */
    public static String snssaiKey(Map<String, Object> slice) {
        int sst = ((Number) slice.get("sst")).intValue();
        Object sd = slice.get("sd");
        if (sd == null || sd.toString().isBlank()) {
            return String.format("%02x", sst);
        }
        return String.format("%02x%s", sst, sd.toString().toLowerCase(Locale.ROOT));
    }

    private static Map<String, Object> slice(SliceDefinition slice, boolean defaultSlice) {
        Map<String, Object> session = new LinkedHashMap<>();
        session.put("name", slice.dnn());
        session.put("type", PDU_TYPE_IPV4);
        session.put("qos", Map.of(
                "index", slice.fiveQi(),
                "arp", Map.of(
                        "priority_level", slice.arpPriority(),
                        "pre_emption_capability", PREEMPT_CAP_DISABLED,
                        "pre_emption_vulnerability", PREEMPT_VULN_NOT_PREEMPTABLE)));
        session.put("ambr", Map.of(
                "uplink", bitrate(slice.uplink()),
                "downlink", bitrate(slice.downlink())));

        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("sst", slice.sst());
        doc.put("sd", slice.sd());
        doc.put("default_indicator", defaultSlice);
        doc.put("session", List.of(session));
        return doc;
    }

    /** « 10 Mbps » → {value: 10, unit: 2}. Unités WebUI : 0 bps, 1 Kbps, 2 Mbps, 3 Gbps, 4 Tbps. */
    static Map<String, Object> bitrate(String text) {
        String[] parts = text.trim().split("\\s+");
        if (parts.length != 2) {
            throw new IllegalArgumentException("Débit attendu « 10 Mbps », reçu : " + text);
        }
        int value = Integer.parseInt(parts[0]);
        int unit = switch (parts[1].toLowerCase(Locale.ROOT)) {
            case "bps" -> 0;
            case "kbps" -> 1;
            case "mbps" -> 2;
            case "gbps" -> 3;
            case "tbps" -> 4;
            default -> throw new IllegalArgumentException("Unité de débit inconnue : " + parts[1]);
        };
        Map<String, Object> bitrate = new LinkedHashMap<>();
        bitrate.put("value", value);
        bitrate.put("unit", unit);
        return bitrate;
    }
}
