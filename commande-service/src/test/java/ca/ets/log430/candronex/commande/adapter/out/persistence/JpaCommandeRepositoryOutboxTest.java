
package ca.ets.log430.candronex.commande.adapter.out.persistence;

import ca.ets.log430.candronex.commande.domain.*;
import ca.ets.log430.candronex.commun.domaine.ClientId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.test.context.TestPropertySource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@TestPropertySource(properties = "candronex.activation.mode=KAFKA")
@DataJpaTest
@Import({
        CommandeMapper.class,
        CommandeOutboxWriter.class,
        JpaCommandeRepository.class
})
class JpaCommandeRepositoryOutboxTest {

    @Autowired
    private JpaCommandeRepository repository;

    @Autowired
    private CommandeJpaRepository commandes;

    @Autowired
    private OutboxEventJpaRepository outbox;

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void memeCleNeCreeQuUnEvenementOutbox() {

        var caracteristiques = new CaracteristiquesFigees(
                2, "000001", "c2", 7, 2,
                "20 Mbps", "20 Mbps"
        );

        var premiere = Commande.creer(
                new ClientId("CLIENT-001"),
                new CleIdempotence("meme-cle"),
                List.of(ElementCommande.nouveau(
                        new DroneId("DRN-001"),
                        new TypeService("C2"),
                        caracteristiques))
        );

        var deuxieme = Commande.creer(
                new ClientId("CLIENT-001"),
                new CleIdempotence("meme-cle"),
                List.of(ElementCommande.nouveau(
                        new DroneId("DRN-001"),
                        new TypeService("C2"),
                        caracteristiques))
        );

        var resultat1 = repository.enregistrerSiAbsent(premiere);
        var resultat2 = repository.enregistrerSiAbsent(deuxieme);

        assertThat(resultat2.id()).isEqualTo(resultat1.id());
        assertThat(commandes.count()).isEqualTo(1);
        assertThat(outbox.count()).isEqualTo(1);

        String payload = outbox.findAll().get(0).getPayload();

        assertThat(payload)
                .contains("\"droneId\":\"DRN-001\"")
                .contains("\"typeService\":\"C2\"")
                .contains("\"fiveQi\":7");

        assertThat(
                outbox.findTop20ByPublishedAtIsNullOrderByCreatedAtAsc()
        ).hasSize(1);
    }
}
