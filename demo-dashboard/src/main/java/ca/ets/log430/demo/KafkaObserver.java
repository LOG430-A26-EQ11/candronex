package ca.ets.log430.demo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.function.BooleanSupplier;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class KafkaObserver {
    private static final int CAPACITY = 2500;
    private static final int MAX_EVENT_CHARS = 32768;
    private final ArrayDeque<Observed> history = new ArrayDeque<>();
    private final Semaphore streams = new Semaphore(16);
    private final ObjectMapper json;
    private final String bootstrap;
    private Thread worker;
    private long sequence = System.currentTimeMillis() * 1000;
    private volatile boolean polling;

    KafkaObserver(ObjectMapper json, @Value("${dashboard.kafka}") String bootstrap) {
        this.json = json;
        this.bootstrap = bootstrap;
    }

    @PostConstruct
    void start() {
        worker = Thread.ofPlatform().daemon().name("dashboard-kafka-observer").start(this::observe);
    }

    @PreDestroy
    void stop() throws InterruptedException {
        worker.interrupt();
        worker.join(5000);
    }

    private void observe() {
        while (!Thread.currentThread().isInterrupted()) {
            try (var consumer = new KafkaConsumer<String, String>(Map.of(
                    "bootstrap.servers", bootstrap,
                    "group.id", "candronex-demo-dashboard-observer-v1",
                    "enable.auto.commit", "false",
                    "auto.offset.reset", "latest",
                    "allow.auto.create.topics", "false",
                    "isolation.level", "read_committed",
                    "fetch.max.bytes", "4194304",
                    "max.poll.records", "250"), new StringDeserializer(), new StringDeserializer())) {
                consumer.subscribe(List.of("candronex.commande.charge192.parservice.v1",
                        "candronex.activation.v1"));
                while (!Thread.currentThread().isInterrupted()) {
                    var records = consumer.poll(Duration.ofSeconds(1));
                    polling = !consumer.assignment().isEmpty();
                    records.forEach(this::capture);
                }
            } catch (RuntimeException ex) {
                if (Thread.currentThread().isInterrupted()
                        || ex instanceof org.apache.kafka.common.errors.InterruptException) return;
                LoggerFactory.getLogger(getClass()).warn("Observateur Kafka déconnecté ({})",
                        ex.getClass().getSimpleName());
            } finally {
                polling = false;
            }
            try {
                Thread.sleep(3000);
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void capture(ConsumerRecord<String, String> record) {
        if (record.value() == null || record.value().length() > MAX_EVENT_CHARS) return;
        try {
            JsonNode payload = json.readTree(record.value());
            if (payload == null || !payload.path("clientId").isTextual()
                    || payload.path("clientId").asText().isBlank()
                    || !payload.path("eventType").isTextual()) return;
            synchronized (history) {
                history.addLast(new Observed(++sequence, payload.path("clientId").asText(),
                        record.topic(), record.partition(), record.offset(), Instant.ofEpochMilli(record.timestamp()),
                        Instant.now(), payload, record.value()));
                if (history.size() > CAPACITY) history.removeFirst();
                history.notifyAll();
            }
        } catch (IOException invalidJson) {
            // Les événements sans enveloppe vérifiable sont écartés.
        }
    }

    record Observed(long id, String tenant, String topic, int partition, long offset,
                    Instant kafkaTimestamp, Instant observedAt, JsonNode payload, String raw) {}

    void stream(String tenant, Long last, OutputStream out, BooleanSupplier valid) throws IOException {
        if (!streams.tryAcquire()) {
            out.write("retry: 10000\nevent: status\ndata: {\"busy\":true}\n\n".getBytes(StandardCharsets.UTF_8));
            return;
        }
        try {
            long cursor = last == null ? 0 : last;
            Instant deadline = Instant.now().plusSeconds(55);
            while (valid.getAsBoolean() && Instant.now().isBefore(deadline)) {
                List<Observed> batch;
                synchronized (history) {
                    long after = cursor > sequence ? 0 : cursor;
                    batch = history.stream().filter(event -> event.id() > after && tenant.equals(event.tenant()))
                            .limit(100).toList();
                    if (batch.isEmpty()) {
                        cursor = sequence;
                        try {
                            history.wait(2500);
                        } catch (InterruptedException stopped) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                    }
                }
                if (!valid.getAsBoolean()) break;
                if (batch.isEmpty()) {
                    out.write(("event: status\ndata: {\"polling\":" + polling + "}\n\n")
                            .getBytes(StandardCharsets.UTF_8));
                }
                for (Observed event : batch) {
                    if (!valid.getAsBoolean()) return;
                    cursor = event.id();
                    out.write(("id: " + cursor + "\ndata: " + json.writeValueAsString(event) + "\n\n")
                            .getBytes(StandardCharsets.UTF_8));
                }
                out.flush();
            }
        } finally {
            streams.release();
        }
    }
}
