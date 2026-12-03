package ca.ets.log430.candronex.slice.adapter.out.reseau;

import ca.ets.log430.candronex.slice.domain.ConfigurationSlice;
import ca.ets.log430.candronex.slice.domain.IdentiteReseau;
import ca.ets.log430.candronex.slice.domain.NetworkProvisioningPort;
import ca.ets.log430.candronex.slice.domain.ResultatProvisionnement;
import ca.ets.log430.candronex.slice.domain.ResultatProvisionnement.Issue;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Garde-fou réseau : au plus N appels simultanés, jamais deux pour le même drone, et une place n'est
 * jamais occupée par un appel qui attend son tour derrière un autre appel du même drone.
 */
class ReseauBorneTest {

    private static final ConfigurationSlice C2 = new ConfigurationSlice(2, "000001", "dronecmd", 80, 1, "10 Mbps", "10 Mbps");

    /** Faux réseau lent qui mesure les appels simultanés, au total et par IMSI. */
    private static final class ReseauLent implements NetworkProvisioningPort {
        private final long latenceMs;
        final AtomicInteger enCours = new AtomicInteger();
        final AtomicInteger maxEnCours = new AtomicInteger();
        final Map<String, AtomicInteger> parImsi = new ConcurrentHashMap<>();
        final AtomicInteger maxMemeImsi = new AtomicInteger();

        ReseauLent(long latenceMs) {
            this.latenceMs = latenceMs;
        }

        @Override
        public ResultatProvisionnement appliquer(IdentiteReseau abonne, ConfigurationSlice configuration) {
            AtomicInteger memeImsi = parImsi.computeIfAbsent(abonne.imsi(), k -> new AtomicInteger());
            maxEnCours.accumulateAndGet(enCours.incrementAndGet(), Math::max);
            maxMemeImsi.accumulateAndGet(memeImsi.incrementAndGet(), Math::max);
            try {
                Thread.sleep(latenceMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                enCours.decrementAndGet();
                memeImsi.decrementAndGet();
            }
            return ResultatProvisionnement.succes();
        }
    }

    private static IdentiteReseau drone(int n) {
        return new IdentiteReseau("20893" + String.format("%010d", n));
    }

    @Test
    void auPlusNAppelsSimultanesVersLeReseau() throws Exception { // fan-out d'une flotte : 50 drones, limite 4
        ReseauLent reseau = new ReseauLent(100);
        ReseauBorne borne = new ReseauBorne(reseau, 4);

        List<ResultatProvisionnement> resultats;
        try (var executeur = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<ResultatProvisionnement>> futurs = IntStream.range(0, 50)
                    .mapToObj(i -> executeur.submit(() -> borne.appliquer(drone(i), C2))).toList();
            resultats = futurs.stream().map(ReseauBorneTest::attendre).toList();
        }

        assertThat(resultats).extracting(ResultatProvisionnement::issue).containsOnly(Issue.SUCCES);
        assertThat(reseau.maxEnCours.get()).isEqualTo(4);   // la limite est atteinte, jamais dépassée
        assertThat(borne.appelsEnCours()).isZero();         // toutes les places sont rendues
    }

    @Test
    void lesAppelsDUnMemeDronePassentLUnApresLAutre() throws Exception {
        ReseauLent reseau = new ReseauLent(100);
        ReseauBorne borne = new ReseauBorne(reseau, 16);

        try (var executeur = Executors.newVirtualThreadPerTaskExecutor()) {
            IntStream.range(0, 4).mapToObj(i -> executeur.submit(() -> borne.appliquer(drone(1), C2)))
                    .toList().forEach(ReseauBorneTest::attendre);
        }

        assertThat(reseau.maxMemeImsi.get()).isEqualTo(1);
    }

    @Test
    void unAppelQuiAttendSonDroneNOccupePasDePlace() throws Exception {
        // 2 places. Le drone A envoie 2 éléments, puis le drone B arrive. Si A occupait les 2 places
        // (dont une juste pour attendre son propre verrou), B attendrait la fin du 1er élément de A (~2 × latence).
        long latence = 400;
        ReseauBorne borne = new ReseauBorne(new ReseauLent(latence), 2);

        long dureeB;
        try (var executeur = Executors.newVirtualThreadPerTaskExecutor()) {
            executeur.submit(() -> borne.appliquer(drone(1), C2));
            executeur.submit(() -> borne.appliquer(drone(1), C2));
            Thread.sleep(50);   // les deux éléments de A sont arrivés
            long debut = System.nanoTime();
            attendre(executeur.submit(() -> borne.appliquer(drone(2), C2)));
            dureeB = Duration.ofNanos(System.nanoTime() - debut).toMillis();
        }

        assertThat(dureeB).isLessThan(latence * 3 / 2);   // B est servi tout de suite, pas après A
    }

    @Test
    void uneLimiteInferieureAUnEstRefusee() {
        assertThatThrownBy(() -> new ReseauBorne(new ReseauLent(0), 0)).isInstanceOf(IllegalArgumentException.class);
    }

    private static <T> T attendre(Future<T> futur) {
        try {
            return futur.get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
