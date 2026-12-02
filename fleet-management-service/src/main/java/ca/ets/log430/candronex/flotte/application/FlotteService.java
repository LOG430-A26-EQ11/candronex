package ca.ets.log430.candronex.flotte.application;

import ca.ets.log430.candronex.commun.domaine.ClientId;
import ca.ets.log430.candronex.commun.domaine.DonneeInvalideException;
import ca.ets.log430.candronex.flotte.domain.Flotte;
import ca.ets.log430.candronex.flotte.domain.FlotteRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import ca.ets.log430.candronex.flotte.domain.FlotteIntrouvableException;
import ca.ets.log430.candronex.flotte.domain.VerificationDronePort;
import java.util.List;
import java.util.HashSet;
import java.util.UUID;

@Service
public class FlotteService {
    private final FlotteRepository repository;
    private final VerificationDronePort verificationDrone;

    public FlotteService(FlotteRepository repository, VerificationDronePort verificationDrone) {
        this.repository = repository;
        this.verificationDrone = verificationDrone;
    }

    public Composition creer(ClientId clientId, String nom, List<String> droneIds) {
        if (nom == null || nom.isBlank() || nom.length() > 100) {
            throw new DonneeInvalideException(
                    "NOM_FLOTTE_INVALIDE",
                    "Le nom de la flotte doit contenir entre 1 et 100 caractères."
            );
        }

        List<String> drones = droneIds == null ? List.of() : droneIds;
        if (drones.stream().anyMatch(id -> id == null || !id.matches("[A-Za-z0-9-]{1,64}"))) {
            throw new DonneeInvalideException("DRONE_ID_INVALIDE", "Identifiant de drone invalide.");
        }
        if (new HashSet<>(drones).size() != drones.size()) {
            throw new DonneeInvalideException("DRONE_EN_DOUBLE", "La flotte contient un identifiant de drone en double.");
        }
        List<String> composition = drones.stream().sorted().toList();
        composition.forEach(verificationDrone::verifier);

        Flotte flotte = Flotte.creer(clientId, nom);
        repository.sauvegarder(flotte, composition);
        return new Composition(flotte, composition);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Composition consulter(ClientId clientId, UUID id) {
        Flotte flotte = trouverFlotte(clientId, id);
        return new Composition(flotte, repository.listerDrones(clientId, id));
    }

    private Flotte trouverFlotte(ClientId clientId, UUID id) {
        return repository.trouver(clientId, id).orElseThrow(FlotteIntrouvableException::new);
    }

    public void ajouterDrone(ClientId clientId, UUID flotteId, String droneId) {
        trouverFlotte(clientId, flotteId);
        verificationDrone.verifier(droneId);
        repository.ajouterDrone(clientId, flotteId, droneId);
    }
    public void retirerDrone(ClientId clientId, UUID flotteId, String droneId) {
        trouverFlotte(clientId, flotteId);
        repository.retirerDrone(clientId, flotteId, droneId);
    }

    public record Composition(Flotte flotte, List<String> drones) {}
}

