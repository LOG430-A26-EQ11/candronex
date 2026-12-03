package ca.ets.log430.candronex.slice.application;

import ca.ets.log430.candronex.slice.domain.*;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class CycleVieActivationServiceTest {
    private final ServiceRepositoryEnMemoire inventaire = new ServiceRepositoryEnMemoire();
    private final CycleVieActivationRepository cycle = mock(CycleVieActivationRepository.class);
    private final NetworkProvisioningPort reseau = mock(NetworkProvisioningPort.class);
    private final IdentiteReseauPort identites = (c,d) -> Optional.of(new IdentiteReseau("999700000000600"));
    private final Clock horloge = Clock.systemUTC();
    private final CycleVieActivationService service = new CycleVieActivationService(inventaire, cycle, identites, reseau, horloge, 120000);

    private DemanderActivationCommand demande() {
        return new DemanderActivationCommand("inspectra-demo", UUID.randomUUID(), UUID.randomUUID(), "DRONE-001", "C2", Instant.now(), 2,"000001","c2",7,2,"20 Mbps","20 Mbps");
    }
    private Service creer(DemanderActivationCommand d) {
        var s = Service.demander(new OrigineCommande(d.commandeId(), d.elementId()), new ca.ets.log430.candronex.commun.domaine.ClientId(d.clientId()), new DroneId(d.droneId()), d.typeService(), new ConfigurationSlice(d.sst(),d.sd(),d.dnn(),d.fiveQi(),d.arp(),d.ambrMontant(),d.ambrDescendant()), d.acceptedAt());
        inventaire.enregistrerSiAbsent(s);
        when(cycle.verrouiller(any())).thenAnswer(i -> inventaire.trouver(i.getArgument(0)).orElseThrow());
        return s;
    }
    @Test void repriseCibleeEtRejeu() {
        var d = demande(); var s = creer(d); s.echouer("Panne", Instant.now());
        UUID event = UUID.randomUUID();
        when(cycle.enregistrerEvenement(event, d.elementId())).thenReturn(true,false);
        when(reseau.verifier(any(),any())).thenReturn(EtatConfigurationReseau.ABSENTE);
        when(reseau.appliquer(any(),any())).thenReturn(ResultatProvisionnement.succes());
        service.traiter(event,"RepriseConfigurationDemandee",d);
        service.traiter(event,"RepriseConfigurationDemandee",d);
        assertThat(s.etat()).isEqualTo(EtatService.ACTIF);
        assertThat(s.causeEchec()).isEmpty();
        verify(reseau,times(1)).appliquer(any(),any());
    }
    @Test void repriseNeRejouePasUnServiceActif() {
        var d = demande(); var s = creer(d); s.demarrerActivation(); s.confirmerActivation(Instant.now());
        when(cycle.enregistrerEvenement(any(),any())).thenReturn(true);
        service.traiter(UUID.randomUUID(),"RepriseConfigurationDemandee",d);
        assertThat(s.etat()).isEqualTo(EtatService.ACTIF); verifyNoInteractions(reseau);
    }
    @Test void annuleSansAppelReseau() {
        var d = demande(); var s = creer(d);
        when(cycle.enregistrerEvenement(any(),any())).thenReturn(true);
        service.traiter(UUID.randomUUID(),"AnnulationConfigurationDemandee",d);
        assertThat(s.etat()).isEqualTo(EtatService.ANNULE); verifyNoInteractions(reseau);
    }
    @Test void compensationRetireLaSlice() {
        var d = demande(); var s = creer(d); s.demarrerActivation(); s.confirmerActivation(Instant.now());
        when(cycle.enregistrerEvenement(any(),any())).thenReturn(true);
        when(reseau.retirer(any(),any())).thenReturn(ResultatProvisionnement.succes());
        service.traiter(UUID.randomUUID(),"AnnulationConfigurationDemandee",d);
        assertThat(s.etat()).isEqualTo(EtatService.COMPENSE); verify(reseau).retirer(any(),any());
    }
    @Test void etatInconnuNeDeclenchePasDeDoubleActivation() {
        var d = demande(); var s = creer(d); s.demarrerActivation(); s.marquerIndetermine("Timeout", Instant.now());
        when(cycle.enregistrerEvenement(any(),any())).thenReturn(true);
        when(reseau.verifier(any(),any())).thenReturn(EtatConfigurationReseau.INDETERMINEE);
        service.traiter(UUID.randomUUID(),"RepriseConfigurationDemandee",d);
        assertThat(s.etat()).isEqualTo(EtatService.ECHEC_INDETERMINE); verify(reseau,never()).appliquer(any(),any());
    }
    @Test void reconciliationConfirmeSansRejouer() {
        var d = demande(); var s = creer(d); s.demarrerActivation();
        when(cycle.activationExpiree(any(),any())).thenReturn(true);
        when(reseau.verifier(any(),any())).thenReturn(EtatConfigurationReseau.APPLIQUEE);
        service.recuperer(s.id());
        assertThat(s.etat()).isEqualTo(EtatService.ACTIF); verify(reseau,never()).appliquer(any(),any());
    }
    @Test void compensationRefuseeSiAutreAssociation() {
        var d = demande(); var s = creer(d); s.demarrerActivation(); s.confirmerActivation(Instant.now());
        when(cycle.enregistrerEvenement(any(),any())).thenReturn(true);
        when(cycle.autreAssociationPotentielle(s)).thenReturn(true);
        service.traiter(UUID.randomUUID(),"AnnulationConfigurationDemandee",d);
        assertThat(s.etat()).isEqualTo(EtatService.ECHEC_COMPENSATION); verifyNoInteractions(reseau);
    }
}
