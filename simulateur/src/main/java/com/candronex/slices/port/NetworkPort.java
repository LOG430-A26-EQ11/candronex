package com.candronex.slices.port;

import com.candronex.slices.domain.DroneSubscriber;
import com.candronex.slices.domain.SliceDefinition;

import java.util.List;

/**
 * Port sortant : ce dont le domaine a besoin du réseau 5G.
 * Implémenté par {@code Open5GsAdapter}.
 */
public interface NetworkPort {

    /** Crée l'abonné s'il n'existe pas, sinon remplace son profil, avec exactement ces slices. */
    void provision(DroneSubscriber drone, List<SliceDefinition> slices);

    /** Slices (clés S-NSSAI) actuellement souscrites par le drone, telles que le cœur les rapporte. */
    List<String> subscribedSlices(DroneSubscriber drone);

    /** Retire l'abonné du cœur. */
    void deprovision(DroneSubscriber drone);
}
