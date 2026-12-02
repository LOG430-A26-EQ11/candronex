
package ca.ets.log430.candronex.slice.adapter.in.kafka;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.kafka.listener.DefaultErrorHandler;

import static org.assertj.core.api.Assertions.assertThat;

class KafkaErrorConfigurationTest {

    private final ApplicationContextRunner contexte =
            new ApplicationContextRunner()
                    .withConfiguration(AutoConfigurations.of(
                            KafkaAutoConfiguration.class
                    ))
                    .withUserConfiguration(
                            KafkaErrorConfiguration.class
                    );

    @Test
    void activeLeGestionnaireQuandKafkaEstActive() {

        contexte.withPropertyValues(
                "candronex.kafka.consumer-enabled=true"
        ).run(ctx -> {

            assertThat(ctx).hasNotFailed();

            assertThat(ctx)
                    .hasSingleBean(DefaultErrorHandler.class);
        });
    }

    @Test
    void desactiveLeGestionnaireQuandKafkaEstDesactive() {

        contexte.withPropertyValues(
                "candronex.kafka.consumer-enabled=false"
        ).run(ctx -> {

            assertThat(ctx).hasNotFailed();

            assertThat(ctx)
                    .doesNotHaveBean(DefaultErrorHandler.class);
        });
    }
}
