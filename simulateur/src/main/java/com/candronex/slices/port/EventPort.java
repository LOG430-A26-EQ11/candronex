package com.candronex.slices.port;

import java.util.List;
import java.util.Map;

/**
 * Port sortant : les événements de session constatés par le réseau (PDU_SES_EST, PDU_SES_REL…).
 * Implémenté par {@code SessionProbeAdapter} (la sonde du SMF) ; une NEF pourrait le remplacer.
 */
public interface EventPort {

    /** Derniers événements, du plus récent au plus ancien. {@code supi} nul : tous les drones. */
    List<Map<String, Object>> recentEvents(String supi, int limit);

    /** La source d'événements ne répond pas. */
    class UnavailableException extends RuntimeException {
        public UnavailableException(String message) {
            super(message);
        }
    }
}
