package ca.ets.log430.candronex.slice.adapter.out.reseau;

import ca.ets.log430.candronex.slice.domain.ConfigurationSlice;
import ca.ets.log430.candronex.slice.domain.IdentiteReseau;
import ca.ets.log430.candronex.slice.domain.ResultatProvisionnement.Issue;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Le mock doit être réaliste : latence configurable, échecs selon le taux, délai dépassé = issue indéterminée. */
class MockOpen5GSAdapterTest {

    private static final IdentiteReseau ABONNE = new IdentiteReseau("999700000010231");
    private static final ConfigurationSlice C2 = new ConfigurationSlice(2, "000001", "c2", 7, 2, "20 Mbps", "20 Mbps");

    private MockOpen5GSAdapter mock(long min, long max, double tauxEchec, long delaiAttente) {
        return new MockOpen5GSAdapter(min, max, tauxEchec, delaiAttente, new Random(42));
    }

    @Test
    void tauxDEchecNulDonneToujoursUnSucces() { // valeur par défaut de l'énoncé : 0 %
        MockOpen5GSAdapter reseau = mock(1, 5, 0.0, 1000);

        for (int i = 0; i < 20; i++) {
            assertThat(reseau.appliquer(ABONNE, C2).issue()).isEqualTo(Issue.SUCCES);
        }
    }

    @Test
    void tauxDEchecForceACentPourCentDonneToujoursUnEchecCertain() { // scénario de test exigé par l'énoncé
        MockOpen5GSAdapter reseau = mock(1, 5, 1.0, 1000);

        for (int i = 0; i < 20; i++) {
            var resultat = reseau.appliquer(ABONNE, C2);
            assertThat(resultat.issue()).isEqualTo(Issue.ECHEC);
            assertThat(resultat.cause()).contains("Échec simulé");
        }
    }

    @Test
    void uneLatenceSuperieureAuDelaiDAttenteDonneUneIssueIndeterminee() {
        MockOpen5GSAdapter reseau = mock(50, 60, 0.0, 10);   // le réseau répond toujours après le délai

        long debut = System.nanoTime();
        var resultat = reseau.appliquer(ABONNE, C2);
        long dureeMs = (System.nanoTime() - debut) / 1_000_000;

        assertThat(resultat.issue()).isEqualTo(Issue.INDETERMINE);
        assertThat(dureeMs).isLessThan(50);   // l'appel est abandonné au délai, sans attendre la réponse
    }

    @Test
    void laLatenceSimuleeResteDansLIntervalleConfigure() {
        MockOpen5GSAdapter reseau = mock(20, 40, 0.0, 1000);

        long debut = System.nanoTime();
        reseau.appliquer(ABONNE, C2);
        long dureeMs = (System.nanoTime() - debut) / 1_000_000;

        assertThat(dureeMs).isBetween(20L, 200L);   // borne haute large : la machine de test peut être lente
    }

    /** Banc A ↔ B : même drone + même service = même tirage, même si les appels arrivent dans un autre ordre. */
    @Test
    void aGraineEgaleLesPannesNeDependentPasDeLOrdreDArrivee() {
        List<String> imsis = new ArrayList<>(IntStream.range(0, 400).mapToObj(i -> "20893%010d".formatted(i)).toList());
        Map<String, Issue> a = issues(new MockOpen5GSAdapter(0, 0, 0.05, 1000, 7L), imsis);
        Collections.shuffle(imsis, new Random(1));
        Map<String, Issue> b = issues(new MockOpen5GSAdapter(0, 0, 0.05, 1000, 7L), imsis);
        Map<String, Issue> autreGraine = issues(new MockOpen5GSAdapter(0, 0, 0.05, 1000, 8L), imsis);

        assertThat(b).isEqualTo(a);
        assertThat(autreGraine).isNotEqualTo(a);
        assertThat(Collections.frequency(a.values(), Issue.ECHEC)).isBetween(8, 36);   // autour de 5 % de 400
    }

    @Test
    void aGraineEgaleLesLatencesSontIdentiquesEtRestentDansLIntervalle() {
        MockOpen5GSAdapter a = new MockOpen5GSAdapter(300, 1500, 0.0, 5000, 7L);
        MockOpen5GSAdapter b = new MockOpen5GSAdapter(300, 1500, 0.0, 5000, 7L);

        List<Long> latences = IntStream.range(0, 200).mapToObj(i -> new IdentiteReseau("20893%010d".formatted(i)))
                .map(drone -> a.tirer(drone, C2).latenceMs()).toList();

        assertThat(IntStream.range(0, 200).mapToObj(i -> new IdentiteReseau("20893%010d".formatted(i)))
                .map(drone -> b.tirer(drone, C2).latenceMs()).toList()).isEqualTo(latences);
        assertThat(latences).allMatch(l -> l >= 300 && l <= 1500);
        assertThat(latences.stream().distinct().count()).isGreaterThan(100);
    }

    /** Une reprise (version B) doit pouvoir réussir : elle avance dans la séquence au lieu de rejouer la même panne. */
    @Test
    void uneNouvelleTentativeAvanceDansLaSequenceReproductible() {
        MockOpen5GSAdapter a = new MockOpen5GSAdapter(0, 0, 0.5, 1000, 7L);
        MockOpen5GSAdapter b = new MockOpen5GSAdapter(0, 0, 0.5, 1000, 7L);

        List<Issue> sequence = IntStream.range(0, 30).mapToObj(i -> a.appliquer(ABONNE, C2).issue()).toList();

        assertThat(sequence).contains(Issue.SUCCES, Issue.ECHEC);
        assertThat(IntStream.range(0, 30).mapToObj(i -> b.appliquer(ABONNE, C2).issue()).toList()).isEqualTo(sequence);
    }

    private static Map<String, Issue> issues(MockOpen5GSAdapter reseau, List<String> imsis) {
        Map<String, Issue> issues = new TreeMap<>();
        imsis.forEach(imsi -> issues.put(imsi, reseau.appliquer(new IdentiteReseau(imsi), C2).issue()));
        return issues;
    }

    @Test
    void refuseUneConfigurationIncoherente() {
        assertThatThrownBy(() -> mock(500, 100, 0.0, 1000)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> mock(1, 5, 1.5, 1000)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void neRevelePasLImsiDansLesJournaux() {
        assertThat(ABONNE.toString()).isEqualTo("99970*******231").doesNotContain("0000010");
    }
}
