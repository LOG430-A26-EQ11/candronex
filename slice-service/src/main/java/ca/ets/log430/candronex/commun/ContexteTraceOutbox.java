package ca.ets.log430.candronex.commun;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import io.opentelemetry.context.propagation.TextMapGetter;

import java.util.List;

public final class ContexteTraceOutbox {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final W3CTraceContextPropagator PROPAGATEUR = W3CTraceContextPropagator.getInstance();
    private static final TextMapGetter<JsonNode> LECTEUR = new TextMapGetter<>() {
        @Override
        public Iterable<String> keys(JsonNode support) {
            return List.of("traceparent", "tracestate");
        }

        @Override
        public String get(JsonNode support, String cle) {
            return support == null ? null : support.path(cle).asText(null);
        }
    };

    private ContexteTraceOutbox() {}

    public static void enregistrer(ObjectNode enveloppe) {
        PROPAGATEUR.inject(Context.current(), enveloppe, ObjectNode::put);
    }

    public static Scope restaurer(String payload) {
        try {
            return PROPAGATEUR.extract(Context.current(), JSON.readTree(payload), LECTEUR).makeCurrent();
        } catch (JsonProcessingException ancienFormat) {
            return Context.current().makeCurrent();
        }
    }
}
