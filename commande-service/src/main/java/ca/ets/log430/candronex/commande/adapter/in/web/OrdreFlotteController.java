package ca.ets.log430.candronex.commande.adapter.in.web;

import ca.ets.log430.candronex.commande.application.OrdreFlotteService;
import ca.ets.log430.candronex.commande.application.CommandeService;
import ca.ets.log430.candronex.commande.application.ResultatCommande;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
public class OrdreFlotteController {
    private final OrdreFlotteService ordreFlotteService;
    @org.springframework.beans.factory.annotation.Value("${candronex.activation.mode:REST}")
    private String modeActivation = "REST";

    private final CommandeService commandeService;

    public OrdreFlotteController(OrdreFlotteService ordreFlotteService, CommandeService commandeService) {
        this.commandeService = commandeService;
        this.ordreFlotteService = ordreFlotteService;
    }

    @io.swagger.v3.oas.annotations.responses.ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Ordre existant"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "Ordre REST"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "202", description = "Ordre Kafka accepté")
    })
    @PostMapping(CommandeController.CHEMIN + "/flotte")
    public ResponseEntity<CommandeResponse> passer(
            @AuthenticationPrincipal Jwt jeton,
            @RequestHeader(value = "Idempotency-Key", required = false) String cleIdempotence,
            @Valid @RequestBody OrdreFlotteRequest requete) {
        ResultatCommande resultat = ordreFlotteService.passer(
                jeton.getClaimAsString("azp"),
                cleIdempotence,
                requete.flotteId(),
                requete.submittedAt(),
                requete.typesService());

        CommandeResponse corps = CommandeResponse.depuis(resultat.commande());
        if (!resultat.nouvelle()) {
            return ResponseEntity.ok(corps);
        }

        URI emplacement = URI.create(CommandeController.CHEMIN + "/" + corps.commandeId());
        return "KAFKA".equalsIgnoreCase(modeActivation)
                ? ResponseEntity.accepted().location(emplacement).body(corps)
                : ResponseEntity.created(emplacement).body(corps);
    }

    @GetMapping("/internal/flottes/{flotteId}/ordres/{ordreId}")
    public CommandeResponse consulter(
            @AuthenticationPrincipal Jwt jeton,
            @PathVariable("flotteId") UUID flotteId,
            @PathVariable("ordreId") UUID ordreId) {
        return CommandeResponse.depuis(
                commandeService.consulterOrdreFlotte(jeton.getClaimAsString("azp"), flotteId, ordreId));
    }

    public record OrdreFlotteRequest(
            @NotNull UUID flotteId,
            @NotEmpty List<@NotBlank String> typesService,
            @Schema(description = "Facultatif : heure d'envoi selon le client, conservée pour la mesure d'UC-17",
                    example = "2026-12-02T15:04:05.123Z") Instant submittedAt) {}
}