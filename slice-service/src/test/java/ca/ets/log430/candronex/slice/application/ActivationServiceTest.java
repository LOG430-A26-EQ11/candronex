package ca.ets.log430.candronex.slice.application;

import ca.ets.log430.candronex.slice.domain.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import ca.ets.log430.candronex.slice.adapter.in.kafka.CommandeAccepteeConsumer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests unitaires de UC-06 : scénario principal et flux alternatifs.
 * L'exécuteur est synchrone (Runnable::run) : l'activation est terminée quand demander() retourne.
 */
class ActivationServiceTest {

    static final Instant ACCEPTEE = Instant.parse("2026-10-29T12:00:00Z");
    static final Instant MAINTENANT = ACCEPTEE.plusMillis(900);

    private ServiceRepositoryEnMemoire inventaire;
    private final AtomicInteger appelsAuReseau = new AtomicInteger();
    private ResultatProvisionnement reponseDuReseau;
    private Optional<IdentiteReseau> identite;
    private boolean droneServiceInjoignable;
    private ActivationService service;

    @BeforeEach
    void preparer() {
        inventaire = new ServiceRepositoryEnMemoire();
        reponseDuReseau = ResultatProvisionnement.succes();
        identite = Optional.of(new IdentiteReseau("999700000010231"));
        droneServiceInjoignable = false;

        IdentiteReseauPort drones = (client, drone) -> {
            if (droneServiceInjoignable) throw new IdentiteReseauIndisponibleException("drone-service injoignable");
            return identite;
        };
        NetworkProvisioningPort reseau = (abonne, configuration) -> {
            appelsAuReseau.incrementAndGet();
            return reponseDuReseau;
        };
        service = new ActivationService(inventaire, drones, reseau, Runnable::run,
                Clock.fixed(MAINTENANT, ZoneOffset.UTC));
    }

    private DemanderActivationCommand demande(UUID commandeId, UUID elementId) {
        return new DemanderActivationCommand("inspectra-demo", commandeId, elementId, "DRONE-001", "C2", ACCEPTEE,
                2, "000001", "c2", 7, 2, "20 Mbps", "20 Mbps");
    }

    private Service activer() {
        return service.demander(demande(UUID.randomUUID(), UUID.randomUUID())).service();
    }

    @Test
    void scenarioPrincipalLeServiceDevientActifAvecSonDelai() {
        Service s = activer();

        assertThat(s.etat()).isEqualTo(EtatService.ACTIF);
        assertThat(s.activatedAt()).contains(MAINTENANT);
        assertThat(s.delaiActivation()).contains(Duration.ofMillis(900));
        assertThat(appelsAuReseau).hasValue(1);
    }

    @Test
    void echecForceDuReseauDonneUnEchecAvecSaCause() { // flux 5a (MOCK_TAUX_ECHEC = 100 %)
        reponseDuReseau = ResultatProvisionnement.echec("Échec simulé");

        Service s = activer();

        assertThat(s.etat()).isEqualTo(EtatService.ECHEC);
        assertThat(s.causeEchec()).contains("Échec simulé");
        assertThat(s.activatedAt()).isEmpty();
    }

    @Test
    void delaiDepasseDonneUnEchecIndetermine() { // flux 5b
        reponseDuReseau = ResultatProvisionnement.indetermine("Délai d'attente du réseau dépassé");

        assertThat(activer().etat()).isEqualTo(EtatService.ECHEC_INDETERMINE);
    }

    @Test
    void droneIntrouvableOuNonActifEchoueSansAppelerLeReseau() { // flux 3a
        identite = Optional.empty();

        Service s = activer();

        assertThat(s.etat()).isEqualTo(EtatService.ECHEC);
        assertThat(appelsAuReseau).hasValue(0);
    }

    @Test
    void droneServiceInjoignableEchoueSansAppelerLeReseau() {
        droneServiceInjoignable = true;

        Service s = activer();

        assertThat(s.etat()).isEqualTo(EtatService.ECHEC);
        assertThat(s.causeEchec()).contains("drone-service injoignable");
        assertThat(appelsAuReseau).hasValue(0);
    }

    @Test
    void uneDemandeRepeteeNeCreeNiServiceNiConfigurationEnDouble() { // flux 1b, critère de l'énoncé
        UUID commande = UUID.randomUUID();
        UUID element = UUID.randomUUID();

        ResultatDemande premiere = service.demander(demande(commande, element));
        ResultatDemande rejeu = service.demander(demande(commande, element));

        assertThat(premiere.nouvelle()).isTrue();
        assertThat(rejeu.nouvelle()).isFalse();
        assertThat(rejeu.service().id()).isEqualTo(premiere.service().id());
        assertThat(inventaire.services).hasSize(1);   // une seule association slice <-> drone
        assertThat(appelsAuReseau).hasValue(1);        // une seule configuration réseau
    }

    @Test
    void deuxElementsDeLaMemeCommandeDonnentDeuxServices() { // C2 + Imagerie
        UUID commande = UUID.randomUUID();

        service.demander(demande(commande, UUID.randomUUID()));
        service.demander(demande(commande, UUID.randomUUID()));

        assertThat(service.servicesDeLaCommande("inspectra-demo", commande)).hasSize(2);
        assertThat(service.servicesDeLaCommande("aerotech-demo", commande)).isEmpty(); // isolation entre clients
    }

    @Test
    void neMontrePasLeServiceDUnAutreClient() {
        Service s = activer();

        assertThatThrownBy(() -> service.consulter("aerotech-demo", s.id().valeur().toString()))
                .isInstanceOf(ServiceIntrouvableException.class);
    }


    @Test
    void evenementKafkaRecuDeuxFoisNActiveQuUneFois() {

        var json = new ObjectMapper()
                .registerModule(new JavaTimeModule());

        var consumer = new CommandeAccepteeConsumer(service, json);

        String message = """
            {
              "commandeId": "11111111-1111-1111-1111-111111111111",
              "clientId": "inspectra-demo",
              "acceptedAt": "2026-10-29T12:00:00Z",
              "elements": [
                {
                  "elementId": "22222222-2222-2222-2222-222222222222",
                  "droneId": "DRONE-001",
                  "typeService": "C2",
                  "caracteristiques": {
                    "sst": 2,
                    "sd": "000001",
                    "dnn": "c2",
                    "fiveQi": 7,
                    "arp": 2,
                    "ambrMontant": "20 Mbps",
                    "ambrDescendant": "20 Mbps"
                  }
                }
              ]
            }
            """;

        // Kafka livre le même événement deux fois
        consumer.recevoir(message);
        consumer.recevoir(message);

        // Un seul service et un seul appel réseau
        assertThat(inventaire.services).hasSize(1);
        assertThat(appelsAuReseau).hasValue(1);
    }

    @Test
    void rejeuApresCrashReprendElementEnAttente() {
        var requete = demande(UUID.randomUUID(), UUID.randomUUID());

        IdentiteReseauPort drones = (client, drone) -> identite;
        NetworkProvisioningPort reseau = (abonne, config) -> {
            appelsAuReseau.incrementAndGet();
            return reponseDuReseau;
        };

        Clock clock = Clock.fixed(MAINTENANT, ZoneOffset.UTC);

        // Simule un arrêt avant l'exécution de la tâche
        ActivationService avantCrash = new ActivationService(
                inventaire, drones, reseau, tache -> {}, clock);

        avantCrash.demander(requete);

        // Simule le redémarrage et un événement Kafka rejoué
        ActivationService apresCrash = new ActivationService(
                inventaire, drones, reseau, Runnable::run, clock);

        apresCrash.traiterDepuisKafka(requete);

        var serviceRecupere = inventaire.trouverParOrigine(
                new OrigineCommande(requete.commandeId(), requete.elementId())
        ).orElseThrow();

        assertThat(serviceRecupere.etat()).isEqualTo(EtatService.ACTIF);
        assertThat(appelsAuReseau).hasValue(1);
    }

    @Test
    void rejeuPendantActivationNeRelancePasLeReseau() {
        var requete = demande(UUID.randomUUID(), UUID.randomUUID());

        IdentiteReseauPort drones = (client, drone) -> identite;

        NetworkProvisioningPort reseauQuiPlante = (abonne, config) -> {
            appelsAuReseau.incrementAndGet();
            throw new IllegalStateException("Panne simulée du réseau");
        };

        ActivationService kafka = new ActivationService(
                inventaire,
                drones,
                reseauQuiPlante,
                Runnable::run,
                Clock.fixed(MAINTENANT, ZoneOffset.UTC)
        );

        // Premier traitement : panne pendant le provisionnement
        assertThatThrownBy(() -> kafka.traiterDepuisKafka(requete))
                .isInstanceOf(IllegalStateException.class);

        var servicePersiste = inventaire.trouverParOrigine(
                new OrigineCommande(requete.commandeId(), requete.elementId())
        ).orElseThrow();

        assertThat(servicePersiste.etat())
                .isEqualTo(EtatService.EN_ACTIVATION);

        // Kafka redélivre le même événement
        assertThatThrownBy(() -> kafka.traiterDepuisKafka(requete))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("réconciliation nécessaire");

        // Aucun deuxième appel réseau
        assertThat(appelsAuReseau).hasValue(1);
    }

    @Test
    void reconciliationApresCrashConfirmeConfigurationExistante() {
        var requete = demande(UUID.randomUUID(), UUID.randomUUID());

        IdentiteReseauPort drones = (client, drone) -> identite;

        // Simule une panne pendant le provisionnement.
        NetworkProvisioningPort reseauQuiPlante = (abonne, config) -> {
            appelsAuReseau.incrementAndGet();
            throw new IllegalStateException("Crash simulé");
        };

        Clock clock = Clock.fixed(MAINTENANT, ZoneOffset.UTC);

        ActivationService avantCrash = new ActivationService(
                inventaire, drones, reseauQuiPlante, Runnable::run, clock
        );

        assertThatThrownBy(() -> avantCrash.traiterDepuisKafka(requete))
                .isInstanceOf(IllegalStateException.class);

        Service serviceBloque = inventaire.trouverParOrigine(
                new OrigineCommande(requete.commandeId(), requete.elementId())
        ).orElseThrow();

        assertThat(serviceBloque.etat())
                .isEqualTo(EtatService.EN_ACTIVATION);

        // Après le crash, le réseau indique que la configuration existe.
        NetworkProvisioningPort reseauApresCrash = new NetworkProvisioningPort() {
            @Override
            public ResultatProvisionnement appliquer(
                    IdentiteReseau abonne, ConfigurationSlice config) {
                appelsAuReseau.incrementAndGet();
                return ResultatProvisionnement.succes();
            }

            @Override
            public EtatConfigurationReseau verifier(
                    IdentiteReseau abonne, ConfigurationSlice config) {
                return EtatConfigurationReseau.APPLIQUEE;
            }
        };

        var cycle = org.mockito.Mockito.mock(CycleVieActivationRepository.class);
        org.mockito.Mockito.when(cycle.verrouiller(serviceBloque.id())).thenReturn(serviceBloque);
        org.mockito.Mockito.when(cycle.activationExpiree(
                org.mockito.ArgumentMatchers.eq(serviceBloque.id()), org.mockito.ArgumentMatchers.any())).thenReturn(true);
        new CycleVieActivationService(inventaire, cycle, drones, reseauApresCrash, clock, 120000)
                .recuperer(serviceBloque.id());

        Service resultat = inventaire.trouver(serviceBloque.id()).orElseThrow();

        assertThat(resultat.etat()).isEqualTo(EtatService.ACTIF);
        assertThat(appelsAuReseau).hasValue(1);
    }
}
