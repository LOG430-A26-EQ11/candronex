package com.candronex.slices.application;

import com.candronex.slices.domain.DroneSubscriber;
import com.candronex.slices.domain.SliceDefinition;
import com.candronex.slices.domain.SliceSession;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Le JSON des opérations, identique en MCP et en REST, à la manière des Open APIs du TM Forum :
 * {@code id}, {@code href}, {@code @type}. Les clés K et OPc n'y figurent jamais.
 */
public final class Views {

    private Views() {
    }

    /** Identifiant d'une slice : stable, dérivé du drone et de la spécification, sans rien à stocker. */
    public static String sliceId(DroneSubscriber drone, SliceDefinition slice) {
        return UUID.nameUUIDFromBytes(("candronex:" + drone.imsi() + "/" + slice.name())
                .getBytes(StandardCharsets.UTF_8)).toString();
    }

    /** {@code power} est nul pour une liste : le lire demande d'interroger le simulateur. */
    static Map<String, Object> drone(DroneSubscriber drone, String power) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", drone.imsi());
        body.put("href", "/drone/" + drone.imsi());
        body.put("@type", "Drone");
        body.put("imsi", drone.imsi());
        body.put("supi", drone.supi());
        body.put("msisdn", drone.msisdn());
        if (power != null) {
            body.put("power", power);
        }
        body.put("slice", drone.slices().stream().map(slice -> {
            Map<String, Object> ref = new LinkedHashMap<>();
            ref.put("id", sliceId(drone, slice));
            ref.put("href", "/slice/" + sliceId(drone, slice));
            ref.put("sliceSpecification", slice.name());
            return ref;
        }).toList());
        return body;
    }

    static Map<String, Object> slice(DroneSubscriber drone, SliceDefinition slice, SliceSession session) {
        boolean active = session != null && session.active();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", sliceId(drone, slice));
        body.put("href", "/slice/" + sliceId(drone, slice));
        body.put("@type", "Slice");
        body.put("drone", drone.imsi());
        body.put("sliceSpecification", slice.name());
        body.put("snssai", slice.snssaiKey());
        body.put("dnn", slice.dnn());
        body.put("state", active ? "active" : "inactive");
        if (active) {
            body.put("address", session.address());
        }
        return body;
    }

    static Map<String, Object> specification(SliceDefinition slice) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", slice.name());
        body.put("@type", "SliceSpecification");
        body.put("name", slice.name());
        body.put("sst", slice.sst());
        body.put("sd", slice.sd());
        body.put("snssai", slice.snssaiKey());
        body.put("dnn", slice.dnn());
        body.put("fiveQi", slice.fiveQi());
        body.put("arpPriority", slice.arpPriority());
        body.put("uplink", slice.uplink());
        body.put("downlink", slice.downlink());
        return body;
    }

    /** Une page d'une collection. {@code total} est la taille avant pagination. */
    public record Page(List<Map<String, Object>> items, int total, int offset, int limit) {
    }

    static Page page(List<Map<String, Object>> all, Integer offset, Integer limit) {
        int off = offset == null ? 0 : offset;
        int lim = limit == null ? 20 : limit;
        if (off < 0) {
            throw new IllegalArgumentException("offset doit être >= 0.");
        }
        if (lim < 1 || lim > 100) {
            throw new IllegalArgumentException("limit doit être entre 1 et 100.");
        }
        int from = Math.min(off, all.size());
        int to = Math.min(from + lim, all.size());
        return new Page(List.copyOf(all.subList(from, to)), all.size(), off, lim);
    }
}
