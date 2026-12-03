package ca.ets.log430.candronex.commande.adapter.out.persistence;

import ca.ets.log430.candronex.commande.domain.*;
import ca.ets.log430.candronex.commun.domaine.ClientId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@TestPropertySource(properties = {
        "candronex.activation.mode=KAFKA",
        "CANDRONEX_KAFKA_KEY_PAR_SERVICE=true"
})
@Import({CommandeMapper.class, CommandeOutboxWriter.class, JpaCommandeRepository.class})
class JpaCommandeRepositoryKafkaKeyParServiceTest {

    @Autowired private JpaCommandeRepository repository;
    @Autowired private OutboxEventJpaRepository outbox;

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void c2EtImagerieDuMemeDroneOntDesClesDifferentes() {
        var caracteristiques = new CaracteristiquesFigees(
                2, "000001", "c2", 7, 2, "20 Mbps", "20 Mbps");
        String droneId = "DRONE-EXEMPLE-TEST";
        var commande = Commande.creer(
                new ClientId("CLIENT-TEST"),
                new CleIdempotence(UUID.randomUUID().toString()),
                List.of(
                        ElementCommande.nouveau(new DroneId(droneId), new TypeService("C2"), caracteristiques),
                        ElementCommande.nouveau(new DroneId(droneId), new TypeService("IMAGERIE"), caracteristiques)
                )
        );
        repository.enregistrerSiAbsent(commande);
        var keys = outbox.findAll().stream().map(OutboxEventJpaEntity::getKafkaKey).toList();
        assertThat(keys).hasSize(2).doesNotHaveDuplicates().doesNotContain(droneId);
        String c2 = UUID.nameUUIDFromBytes((droneId + "|C2")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        String imagerie = UUID.nameUUIDFromBytes((droneId + "|IMAGERIE")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        assertThat(keys).containsExactlyInAnyOrder(c2, imagerie);
    }
}
