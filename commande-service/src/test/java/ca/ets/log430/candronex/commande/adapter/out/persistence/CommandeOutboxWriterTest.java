
package ca.ets.log430.candronex.commande.adapter.out.persistence;

import ca.ets.log430.candronex.commande.domain.*;
import ca.ets.log430.candronex.commun.domaine.ClientId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@Import({CommandeOutboxWriter.class, CommandeMapper.class})
class CommandeOutboxWriterTest {

    @Autowired
    private CommandeOutboxWriter writer;

    @Autowired
    private CommandeJpaRepository commandes;

    @Autowired
    private OutboxEventJpaRepository outbox;

    @Test
    void enregistreCommandeEtEvenement() {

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
                new ClientId("CLIENT-001"),
                new CleIdempotence("test-outbox-001"),
                List.of(element)
        );

        writer.enregistrer(
                commande,
                "CommandeAcceptee",
                "{\"message\":\"Test Outbox\"}"
        );

        assertThat(commandes.existsById(
                commande.id().valeur())).isTrue();

        assertThat(outbox.count()).isEqualTo(1);
    }




    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void annuleCommandeSiOutboxEchoue() {

        // Préparer une commande normale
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
                new ClientId("CLIENT-ROLLBACK"),
                new CleIdempotence("test-rollback"),
                List.of(element)
        );

        // Provoquer volontairement une erreur SQL :
        // event_type ne peut contenir que 100 caractères.
        String typeInvalide = "X".repeat(300);

        assertThatThrownBy(() ->
                writer.enregistrer(
                        commande,
                        typeInvalide,
                        "{\"test\":\"rollback\"}"
                )
        ).isInstanceOf(DataIntegrityViolationException.class);

        // Vérifier que la transaction a TOUT annulé
        assertThat(commandes.count()).isZero();
        assertThat(outbox.count()).isZero();
    }

}
