package ca.ets.log430.candronex.flotte.adapter.in.kafka;

import org.apache.kafka.common.TopicPartition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
@ConditionalOnProperty(prefix="candronex.kafka", name="consumer-enabled", havingValue="true")
public class ResultatsKafkaErrorConfig {
    @Bean
    public DefaultErrorHandler resultatsKafkaErrorHandler(KafkaTemplate<Object,Object> kafka) {
        var recoverer = new DeadLetterPublishingRecoverer(kafka,
                (record, erreur) -> new TopicPartition(record.topic()+".DLT", record.partition()));
        recoverer.setFailIfSendResultIsError(true);
        return new DefaultErrorHandler(recoverer, new FixedBackOff(1000L, 2L));
    }
}
