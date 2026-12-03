package ca.ets.log430.candronex.commun;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ContexteTraceOutboxTest {
    @Test
    void restaureLeParentApresLaFrontiereDurable() {
        var parent = SpanContext.create("02a51560ce2d20311d2769e15a914c58", "d213f02a64a080a3",
                TraceFlags.getSampled(), TraceState.getDefault());
        var enveloppe = new ObjectMapper().createObjectNode();
        try (var contexte = Span.wrap(parent).makeCurrent()) {
            ContexteTraceOutbox.enregistrer(enveloppe);
        }
        try (var contexte = ContexteTraceOutbox.restaurer(enveloppe.toString())) {
            assertThat(Span.current().getSpanContext().getTraceId()).isEqualTo(parent.getTraceId());
            assertThat(Span.current().getSpanContext().getSpanId()).isEqualTo(parent.getSpanId());
        }
    }
}
