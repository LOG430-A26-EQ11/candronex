package ca.ets.log430.candronex.flotte.adapter.in.web;

import ca.ets.log430.candronex.commun.domaine.ClientId;
import ca.ets.log430.candronex.flotte.application.FlotteService;
import ca.ets.log430.candronex.flotte.domain.Flotte;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/drone-service/v1/flotte")
public class FlotteController {
    private final FlotteService flotteService;

    public FlotteController(FlotteService flotteService) {
        this.flotteService = flotteService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public FlotteResponse creer(
            @AuthenticationPrincipal Jwt jeton,
            @RequestBody CreerFlotteRequest requete) {
        ClientId clientId = new ClientId(jeton.getClaimAsString("azp"));
        return FlotteResponse.depuis(flotteService.creer(clientId, requete.nom(), requete.droneIds()));
    }

    @GetMapping("/{flotteId}")
    public FlotteResponse consulter(
            @AuthenticationPrincipal Jwt jeton,
            @PathVariable("flotteId") UUID flotteId) {
        ClientId clientId = new ClientId(jeton.getClaimAsString("azp"));
        return FlotteResponse.depuis(flotteService.consulter(clientId, flotteId));
    }
    @PutMapping("/{flotteId}/drones/{droneId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void ajouterDrone(
            @AuthenticationPrincipal Jwt jeton,
            @PathVariable("flotteId") UUID flotteId,
            @PathVariable("droneId") String droneId) {
        ClientId clientId = new ClientId(jeton.getClaimAsString("azp"));
        flotteService.ajouterDrone(clientId, flotteId, droneId);
    }

    @DeleteMapping("/{flotteId}/drones/{droneId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void retirerDrone(
            @AuthenticationPrincipal Jwt jeton,
            @PathVariable("flotteId") UUID flotteId,
            @PathVariable("droneId") String droneId) {
        ClientId clientId = new ClientId(jeton.getClaimAsString("azp"));
        flotteService.retirerDrone(clientId, flotteId, droneId);
    }

    public record CreerFlotteRequest(String nom, List<String> droneIds) {}

    public record FlotteResponse(UUID id, String nom, List<String> drones, long versionComposition) {
        static FlotteResponse depuis(FlotteService.Composition composition) {
            Flotte flotte = composition.flotte();
            return new FlotteResponse(flotte.id(), flotte.nom(), composition.drones(), flotte.versionComposition());
        }
    }
}
