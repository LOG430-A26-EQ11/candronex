package ca.ets.log430.candronex.slice.adapter.in.arriereplan;

import ca.ets.log430.candronex.slice.application.CycleVieActivationService;
import ca.ets.log430.candronex.slice.domain.CycleVieActivationRepository;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix="candronex.kafka", name="consumer-enabled", havingValue="true")
public class ReconciliationActivation {
    private final CycleVieActivationRepository cycle;
    private final CycleVieActivationService service;
    public ReconciliationActivation(CycleVieActivationRepository cycle, CycleVieActivationService service) {
        this.cycle = cycle; this.service = service;
    }
    @Scheduled(fixedDelayString="${candronex.kafka.reconciliation-ms:10000}")
    public void recuperer() {
        for (var id : cycle.activationsExpirees(service.limite())) {
            try { service.recuperer(id); }
            catch (RuntimeException e) { LoggerFactory.getLogger(getClass()).warn("Réconciliation à reprendre pour {}", id.valeur(), e); }
        }
    }
}
