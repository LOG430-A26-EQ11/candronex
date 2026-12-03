package ca.ets.log430.candronex.slice.adapter.out.reseau;

import ca.ets.log430.candronex.slice.domain.ConfigurationSlice;
import ca.ets.log430.candronex.slice.domain.IdentiteReseau;
import ca.ets.log430.candronex.slice.domain.NetworkProvisioningPort;
import ca.ets.log430.candronex.slice.domain.ResultatProvisionnement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Random;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.random.RandomGenerator;

/**
 * Adaptateur de sortie SIMULÉ du NetworkProvisioningPort (Phase 2) : ne se connecte à aucun cœur 5G.
 * Simule une latence aléatoire [min, max] et un taux d'échec, réglés par variables d'environnement.
 * Si la latence tirée dépasse le délai d'attente, l'appel est abandonné : issue INDETERMINE,
 * exactement comme le ferait un adaptateur réel dont la requête au réseau expire.
 *
 * Avec MOCK_GRAINE (banc UC-17), latence et panne dépendent de la graine, du drone, du service et du numéro de
 * tentative, et non de l'ordre d'arrivée : les appels étant parallèles, une seule suite aléatoire partagée
 * donnerait d'autres pannes à chaque exécution. Les versions A et B subissent ainsi exactement le même réseau, à
 * condition d'utiliser les mêmes IMSI. Les tentatives sont comptées en mémoire : redémarrer slice-service entre
 * deux répétitions remet la séquence au début.
 *
 * Sélectionné par NETWORK_ADAPTER=mock (valeur par défaut) : c'est l'adaptateur des mesures UC-17,
 * le vrai réseau (open5gs) sert à la démo et à UC-18. Un seul adaptateur est actif à la fois.
 */
@Component(ReseauConfig.ADAPTATEUR)
@ConditionalOnProperty(name = "candronex.reseau.adaptateur", havingValue = "mock", matchIfMissing = true)
public class MockOpen5GSAdapter implements NetworkProvisioningPort {
    private static final Logger log = LoggerFactory.getLogger(MockOpen5GSAdapter.class);

    private final long latenceMinMs;
    private final long latenceMaxMs;
    private final double tauxEchec;
    private final long delaiAttenteMs;
    /** Générateur à utiliser pour un appel : partagé (hasard libre) ou propre à cet appel (graine fixée). */
    private final BiFunction<IdentiteReseau, ConfigurationSlice, RandomGenerator> hasard;
    @Autowired private MockReseauEtat etatPersistant;
    private final java.util.Set<String> profilsTest = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static String cle(IdentiteReseau abonne, ConfigurationSlice configuration) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest((abonne.imsi() + "|" + configuration.snssai() + "|" + configuration.dnn())
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    @Override
    public ca.ets.log430.candronex.slice.domain.EtatConfigurationReseau verifier(IdentiteReseau abonne, ConfigurationSlice configuration) {
        String cle = cle(abonne, configuration);
        boolean existe = etatPersistant == null ? profilsTest.contains(cle) : etatPersistant.existe(cle);
        return existe ? ca.ets.log430.candronex.slice.domain.EtatConfigurationReseau.APPLIQUEE
                : ca.ets.log430.candronex.slice.domain.EtatConfigurationReseau.ABSENTE;
    }

    @Override
    public ResultatProvisionnement retirer(IdentiteReseau abonne, ConfigurationSlice configuration) {
        String cle = cle(abonne, configuration);
        if (etatPersistant == null) profilsTest.remove(cle); else etatPersistant.retirer(cle);
        return ResultatProvisionnement.succes();
    }

    @Autowired
    public MockOpen5GSAdapter(@Value("${candronex.mock.latence-min-ms}") long latenceMinMs,
                              @Value("${candronex.mock.latence-max-ms}") long latenceMaxMs,
                              @Value("${candronex.mock.taux-echec}") double tauxEchec,
                              @Value("${candronex.mock.delai-attente-ms}") long delaiAttenteMs,
                              @Value("${candronex.mock.graine:}") Long graine) {
        this(latenceMinMs, latenceMaxMs, tauxEchec, delaiAttenteMs, hasardPour(graine));
        log.info("[adapter.out] MockOpen5GSAdapter graine={}", graine == null ? "aucune (hasard libre)" : graine);
    }

    /** Constructeur de test : un générateur à graine fixe rend le hasard reproductible. */
    MockOpen5GSAdapter(long latenceMinMs, long latenceMaxMs, double tauxEchec, long delaiAttenteMs,
                       RandomGenerator hasard) {
        this(latenceMinMs, latenceMaxMs, tauxEchec, delaiAttenteMs, (abonne, configuration) -> hasard);
    }

    private MockOpen5GSAdapter(long latenceMinMs, long latenceMaxMs, double tauxEchec, long delaiAttenteMs,
                               BiFunction<IdentiteReseau, ConfigurationSlice, RandomGenerator> hasard) {
        if (latenceMinMs < 0 || latenceMaxMs < latenceMinMs) {
            throw new IllegalArgumentException("Latence du mock invalide : [" + latenceMinMs + ", " + latenceMaxMs + "]");
        }
        if (tauxEchec < 0 || tauxEchec > 1) {
            throw new IllegalArgumentException("Le taux d'échec du mock doit être entre 0 et 1 : " + tauxEchec);
        }
        this.latenceMinMs = latenceMinMs;
        this.latenceMaxMs = latenceMaxMs;
        this.tauxEchec = tauxEchec;
        this.delaiAttenteMs = delaiAttenteMs;
        this.hasard = hasard;
        log.info("[adapter.out] MockOpen5GSAdapter latence=[{}, {}] ms tauxEchec={} delaiAttente={} ms",
                latenceMinMs, latenceMaxMs, tauxEchec, delaiAttenteMs);
    }

    private static BiFunction<IdentiteReseau, ConfigurationSlice, RandomGenerator> hasardPour(Long graine) {
        if (graine == null) {
            Random partage = new Random();
            return (abonne, configuration) -> partage;
        }
        Map<String, Integer> tentatives = new ConcurrentHashMap<>();
        return (abonne, configuration) -> {
            String element = abonne.imsi() + "|" + configuration.snssai();
            int tentative = tentatives.merge(element, 1, Integer::sum);
            byte[] cle = (graine + "|" + element + "|" + tentative).getBytes(StandardCharsets.UTF_8);
            return new SplittableRandom(UUID.nameUUIDFromBytes(cle).getMostSignificantBits());
        };
    }

    /** Ce que le réseau simulé va faire de cet appel, tiré avant d'attendre. */
    record Tirage(long latenceMs, boolean echec) {}

    Tirage tirer(IdentiteReseau abonne, ConfigurationSlice configuration) {
        RandomGenerator generateur = hasard.apply(abonne, configuration);
        long latence = latenceMinMs
                + (latenceMaxMs > latenceMinMs ? generateur.nextLong(latenceMaxMs - latenceMinMs + 1) : 0);
        return new Tirage(latence, generateur.nextDouble() < tauxEchec);
    }

    @Override
    public ResultatProvisionnement appliquer(IdentiteReseau abonne, ConfigurationSlice configuration) {
        Tirage tirage = tirer(abonne, configuration);
        long latence = tirage.latenceMs();
        log.info("[adapter.out] NetworkProvisioningPort.appliquer imsi={} snssai={} dnn={} latence={} ms",
                abonne, configuration.snssai(), configuration.dnn(), latence);   // imsi masqué par toString()

        if (latence > delaiAttenteMs) {
            attendre(delaiAttenteMs);
            log.warn("[adapter.out] réseau simulé : délai d'attente de {} ms dépassé", delaiAttenteMs);
            return ResultatProvisionnement.indetermine("Délai d'attente du réseau dépassé (" + delaiAttenteMs + " ms)");
        }
        attendre(latence);
        if (tirage.echec()) {
            log.warn("[adapter.out] réseau simulé : échec de la configuration snssai={}", configuration.snssai());
            return ResultatProvisionnement.echec("Échec simulé par le réseau (MOCK_TAUX_ECHEC=" + tauxEchec + ")");
        }
        String cle = cle(abonne, configuration);
        if (etatPersistant == null) profilsTest.add(cle); else etatPersistant.appliquer(cle);
        log.info("[adapter.out] réseau simulé : configuration appliquée snssai={}", configuration.snssai());
        return ResultatProvisionnement.succes();
    }

    private static void attendre(long millisecondes) {
        try {
            Thread.sleep(millisecondes);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
