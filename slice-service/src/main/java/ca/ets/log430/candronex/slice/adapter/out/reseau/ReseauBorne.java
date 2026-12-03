package ca.ets.log430.candronex.slice.adapter.out.reseau;

import ca.ets.log430.candronex.slice.domain.ConfigurationSlice;
import ca.ets.log430.candronex.slice.domain.IdentiteReseau;
import ca.ets.log430.candronex.slice.domain.NetworkProvisioningPort;
import ca.ets.log430.candronex.slice.domain.ResultatProvisionnement;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongConsumer;

/**
 * Garde-fou réseau : décorateur du NetworkProvisioningPort qui enveloppe l'adaptateur actif (mock ou Open5GS).
 * Le domaine voit toujours le même port ; seule la façon d'atteindre le réseau est bornée.
 *
 * 1. Un verrou par IMSI : les appels d'un même drone (C2 puis Imagerie) passent l'un après l'autre.
 *    Le simulateur n'est pas sûr en concurrence pour un même drone (vérifié sur le système réel :
 *    deux POST /drone simultanés donnent un 400 au perdant).
 * 2. Un sémaphore global de N places : au plus N appels simultanés vers le réseau, quel que soit le nombre
 *    d'éléments en attente (fan-out de 200 éléments pour une flotte de 100 drones). Au-delà, on attend :
 *    l'attente est peu coûteuse avec les threads virtuels et devient un retard de consommation visible.
 *
 * L'ordre compte : verrou d'IMSI d'abord, place ensuite. Dans l'ordre inverse, l'Imagerie d'un drone
 * occuperait une place en attendant la fin du C2 du même drone, et jusqu'à la moitié des places seraient perdues.
 *
 * Enveloppe aussi le mock : les variantes A et B du banc ont ainsi exactement la même limite de concurrence.
 * ReentrantLock plutôt que synchronized : avec les threads virtuels de Java 21, un bloc synchronized
 * autour d'une E/S bloquante épinglerait le thread porteur.
 */
public class ReseauBorne implements NetworkProvisioningPort {

    private final NetworkProvisioningPort adaptateur;
    private final int concurrenceMax;
    private final Semaphore places;
    /** Une entrée par drone provisionné, jamais retirée : borné par la taille du parc, négligeable. */
    private final ConcurrentHashMap<String, ReentrantLock> verrous = new ConcurrentHashMap<>();
    /** Reçoit le temps d'attente (ns) avant l'appel réseau : verrou du drone + place. Sans dépendance à Micrometer. */
    private final LongConsumer attenteNanos;

    public ReseauBorne(NetworkProvisioningPort adaptateur, int concurrenceMax) {
        this(adaptateur, concurrenceMax, nanos -> { });
    }

    public ReseauBorne(NetworkProvisioningPort adaptateur, int concurrenceMax, LongConsumer attenteNanos) {
        if (concurrenceMax < 1) {
            throw new IllegalArgumentException("La concurrence maximale vers le réseau doit être >= 1 : " + concurrenceMax);
        }
        this.adaptateur = Objects.requireNonNull(adaptateur, "adaptateur");
        this.concurrenceMax = concurrenceMax;
        this.places = new Semaphore(concurrenceMax, true);   // équitable : premier arrivé, premier servi
        this.attenteNanos = Objects.requireNonNull(attenteNanos, "attenteNanos");
    }

    @Override
    public ResultatProvisionnement appliquer(IdentiteReseau abonne, ConfigurationSlice configuration) {
        long debut = System.nanoTime();
        ReentrantLock verrou = verrous.computeIfAbsent(abonne.imsi(), imsi -> new ReentrantLock());
        verrou.lock();
        try {
            places.acquire();
            attenteNanos.accept(System.nanoTime() - debut);   // attente avant de parler au réseau
            try {
                return adaptateur.appliquer(abonne, configuration);
            } finally {
                places.release();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            // interrompu avant d'obtenir une place : aucune requête n'est partie vers le réseau
            return ResultatProvisionnement.echec("Interrompu en attente d'une place vers le réseau");
        } finally {
            verrou.unlock();
        }
    }

    /** Appels en cours vers le réseau (saturation), pour l'instrumentation. */
    public int appelsEnCours() {
        return concurrenceMax - places.availablePermits();
    }

    /** Appels qui attendent une place. */
    public int appelsEnAttente() {
        return places.getQueueLength();
    }

    public int concurrenceMax() {
        return concurrenceMax;
    }

    NetworkProvisioningPort adaptateur() {
        return adaptateur;
    }
    @Override
    public ca.ets.log430.candronex.slice.domain.EtatConfigurationReseau verifier(
            IdentiteReseau abonne, ConfigurationSlice configuration) {
        return adaptateur.verifier(abonne, configuration);
    }

    @Override
    public ResultatProvisionnement retirer(IdentiteReseau abonne, ConfigurationSlice configuration) {
        return adaptateur.retirer(abonne, configuration);
    }
}
