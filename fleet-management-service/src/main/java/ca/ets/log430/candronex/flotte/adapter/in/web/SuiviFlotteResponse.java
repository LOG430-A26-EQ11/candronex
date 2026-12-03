package ca.ets.log430.candronex.flotte.adapter.in.web;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record SuiviFlotteResponse(
        UUID flotteId,
        UUID ordreId,
        String etatOrdre,
        long versionProjection,
        Instant misAJourLe,
        Instant acceptedAt,
        Instant firstConfiguredAt,
        Instant completedAt,
        Map<String, Long> compteursConfiguration,
        double progressionConfigurationPourcent,
        long nombreDronesConnectes,
        long nombreDronesPrets,
        int page,
        int taille,
        int totalDrones,
        int totalDronesFiltres,
        List<DroneSuivi> drones) {

    public record DroneSuivi(
            String droneId,
            boolean pret,
            List<ServiceSuivi> services) {
        @com.fasterxml.jackson.annotation.JsonProperty("etatDisponibilite")
        public String etatDisponibilite() {
            return pret ? "READY" : "NOT_READY";
        }
    }

    public record ServiceSuivi(
            String typeService,
            String etatConfiguration,
            String etatConnectivite,
            String erreur,
            Instant configuredAt,
            Instant completedAt,
            UUID sessionId,
            Instant connectiviteObserveeLe,
            Instant connectiviteProjeteeLe) {}
}
