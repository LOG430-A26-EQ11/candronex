package ca.ets.log430.candronex.commande.adapter.in.kafka;

import ca.ets.log430.candronex.commande.adapter.out.persistence.ResultatsCommandeWriter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix="candronex.activation", name="mode", havingValue="KAFKA")
public class ResultatsActivationConsumer {
    private final ResultatsCommandeWriter writer;
    private final ObjectMapper json;
    public ResultatsActivationConsumer(ResultatsCommandeWriter writer, ObjectMapper json) { this.writer = writer; this.json = json; }
    @KafkaListener(topics="${candronex.activation.resultat-topic:candronex.activation.v1}", groupId="candronex-commande-resultats-v1")
    public void recevoir(String message) throws Exception { writer.enregistrer(json.readTree(message)); }
}
