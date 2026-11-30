package com.candronex.slices.port;

import com.candronex.slices.domain.DroneSubscriber;
import com.candronex.slices.domain.SliceDefinition;
import com.candronex.slices.domain.SliceSession;

import java.util.List;

/**
 * Port sortant vers le réseau radio : allumer et éteindre un drone, ouvrir et fermer ses sessions.
 * Implémenté par {@code UeransimActivator}. L'abonnement est un autre port, {@link NetworkPort}.
 */
public interface RadioPort {

    /**
     * Allume un drone : démarre son UE sans toucher aux autres drones. Comme un vrai drone, l'UE
     * s'enregistre puis ouvre lui-même ses sessions : l'appel n'attend pas qu'elles soient établies.
     * Si le gNB partagé ne tourne pas, il est démarré avec les slices de {@code fleet}.
     *
     * @return {@code false} si l'UE de ce drone tournait déjà (rien n'est fait)
     */
    boolean start(DroneSubscriber drone, List<DroneSubscriber> fleet, String plmnId);

    /** Vrai si l'UE de ce drone tourne et répond. */
    boolean powered(DroneSubscriber drone);

    /** Sessions actuellement montées pour ce drone. Une slice sans adresse n'est pas active. */
    List<SliceSession> activeSlices(DroneSubscriber drone);

    /**
     * Ouvre une session PDU de plus dans l'UE déjà attaché, sans fermer les autres.
     * L'AMF doit déjà autoriser cette slice pour l'UE. Sans effet si la slice est déjà active.
     */
    void addSession(DroneSubscriber drone, SliceDefinition slice);

    /** Ferme la session PDU de cette slice ; les autres restent ouvertes. Sans effet sans session. */
    void closeSession(DroneSubscriber drone, SliceDefinition slice);

    /** Éteint le drone : il se désenregistre (« switch-off »), le réseau ferme ses sessions. */
    void release(DroneSubscriber drone);
}
