package ca.ets.log430.candronex.commande.adapter.in.web;

import ca.ets.log430.candronex.commande.application.CycleVieCommandeService;
import ca.ets.log430.candronex.commande.domain.CycleVieCommandePort;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping(CommandeController.CHEMIN + "/{commandeId}")
public class CycleVieCommandeController {
    private final CycleVieCommandeService service;
    public CycleVieCommandeController(CycleVieCommandeService service) { this.service = service; }
    public record Cibles(List<UUID> elementIds, String motif) {}

    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "202", description = "Reprise acceptée")
    @PostMapping("/reprise")
    public ResponseEntity<CycleVieCommandePort.Acceptation> reprendre(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID commandeId, @RequestHeader("Idempotency-Key") String cle,
            @RequestBody(required = false) Cibles corps) {
        return ResponseEntity.accepted().body(service.soumettre(jwt.getClaimAsString("azp"), commandeId, cle,
                "REPRISE", corps == null ? null : corps.elementIds(), null));
    }
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "202", description = "Annulation acceptée")
    @PostMapping("/annulation")
    public ResponseEntity<CycleVieCommandePort.Acceptation> annuler(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID commandeId, @RequestHeader("Idempotency-Key") String cle, @RequestBody Cibles corps) {
        return ResponseEntity.accepted().body(service.soumettre(jwt.getClaimAsString("azp"), commandeId, cle,
                "ANNULATION", corps.elementIds(), corps.motif()));
    }
}
