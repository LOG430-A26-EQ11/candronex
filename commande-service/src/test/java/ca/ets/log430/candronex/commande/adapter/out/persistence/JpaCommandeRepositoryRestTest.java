
package ca.ets.log430.candronex.commande.adapter.out.persistence;

import ca.ets.log430.candronex.commande.domain.*;
import ca.ets.log430.candronex.commun.domaine.ClientId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@Import({
        CommandeMapper.class,
        CommandeOutboxWriter.class,
        JpaCommandeRepository.class
})
@TestPropertySource(properties = "candronex.activation.mode=REST")
class JpaCommandeRepositoryRestTest {

    @Autowired
    private JpaCommandeRepository repository;

    @Autowired
    private CommandeJpaRepository commandes;

    @Autowired
    private OutboxEventJpaRepository outbox;

    @Test
    void modeRestEnregistreCommandeSansOutbox() {

        var caracteristiques = new CaracteristiquesFigees(
                2, "000001", "c2", 7, 2,
                "20 Mbps", "20 Mbps"
        );

        var element = ElementCommande.nouveau(
                new DroneId("DRN-001"),
                new TypeService("C2"),
                caracteristiques
        );

        var commande = Commande.creer(
                new ClientId("CLIENT-REST"),
                new CleIdempotence("test-rest-001"),
                List.of(element)
        );

        repository.enregistrerSiAbsent(commande);

        assertThat(commandes.count()).isEqualTo(1);
        assertThat(outbox.count()).isZero();
    }
}
