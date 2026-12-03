
package ca.ets.log430.candronex.commande.adapter.out.persistence;

import ca.ets.log430.candronex.commande.domain.*;
import ca.ets.log430.candronex.commun.domaine.ClientId;

import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.net.Socket;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@Import({
        CommandeMapper.class,
        CommandeOutboxWriter.class,
        JpaCommandeRepository.class
})
@TestPropertySource(properties = "candronex.activation.mode=KAFKA")
class OutboxKafkaReelTest {

    @Autowired
    private JpaCommandeRepository repository;

    @Autowired
    private OutboxEventJpaRepository outbox;

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void publieUnEvenementSurLeVraiKafka() throws Exception {


        try (Socket socket = new Socket("localhost", 29092)) {
            // Kafka semble accessible
        } catch (Exception e) {
            Assumptions.assumeTrue(false, "Kafka local non disponible");
        }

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
                new ClientId("CLIENT-KAFKA"),
                new CleIdempotence("test-kafka-reel"),
                List.of(element)
        );

        // enregistrer commande + événement Outbox
        long avant = outbox.count();
        repository.enregistrerSiAbsent(commande);

        assertThat(outbox.count()).isEqualTo(avant + 1);

        // préparer le véritable producteur Kafka
        var configuration = Map.<String, Object>of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, "localhost:29092",
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.ACKS_CONFIG, "all"
        );

        var factory =
                new DefaultKafkaProducerFactory<String, String>(
                        configuration
                );

        try {
            var kafka = new KafkaTemplate<String, String>(factory);

            var publisher = new OutboxPublisher(
                    outbox,
                    kafka,
                    "candronex.commande.v1"
            );

            // publication réelle sur Kafka
            publisher.publierEnAttente();

            // aucun événement ne doit rester en attente
            assertThat(
                    outbox.findTop20ByPublishedAtIsNullOrderByCreatedAtAsc()
            ).isEmpty();

        } finally {
            factory.destroy();
        }
    }
}
