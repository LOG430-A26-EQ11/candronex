package ca.ets.log430.candronex.commande.application;

import ca.ets.log430.candronex.commande.domain.*;
import ca.ets.log430.candronex.commun.domaine.ClientId;
import ca.ets.log430.candronex.commun.domaine.DonneeInvalideException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import java.util.List;
import java.util.UUID;

@Service
public class CycleVieCommandeService {
    private final CycleVieCommandePort port;
    private final boolean kafka;
    public CycleVieCommandeService(CycleVieCommandePort port, @Value("${candronex.activation.mode:REST}") String mode) {
        this.port = port; this.kafka = "KAFKA".equalsIgnoreCase(mode);
    }
    public CycleVieCommandePort.Acceptation soumettre(String client, UUID ordre, String cle, String action,
                                                        List<UUID> elements, String motif) {
        if (!kafka) throw new DonneeInvalideException("MODE_INVALIDE", "Cette opération nécessite le mode Kafka.");
        new ClientId(client);
        new CleIdempotence(cle);
        if (!List.of("REPRISE", "ANNULATION").contains(action)) throw new IllegalArgumentException("Action inconnue");
        if ("ANNULATION".equals(action) && (motif == null || motif.isBlank() || motif.length() > 200))
            throw new DonneeInvalideException("MOTIF_INVALIDE", "Motif d'annulation obligatoire (200 caractères maximum).");
        if (elements != null && elements.stream().anyMatch(java.util.Objects::isNull))
            throw new DonneeInvalideException("ELEMENT_INVALIDE", "Identifiant d'élément manquant.");
        List<UUID> cibles = elements == null ? List.of() : elements.stream().distinct().sorted().toList();
        return port.soumettre(new CycleVieCommandePort.Demande(ordre, client, cle, action, cibles, motif));
    }
}
