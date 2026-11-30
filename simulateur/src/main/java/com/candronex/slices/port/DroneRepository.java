package com.candronex.slices.port;

import com.candronex.slices.domain.DroneSubscriber;
import com.candronex.slices.domain.SliceDefinition;

import java.util.List;
import java.util.Optional;

/**
 * Port sortant : où sont gardés les drones enregistrés, le catalogue des slices et les slices de chaque drone.
 * Implémenté par {@code YamlDroneRepository} (config/drones.yaml et config/slices.yaml) ; une base de données
 * pourrait le remplacer sans toucher au service.
 */
public interface DroneRepository {

    /** Tous les drones enregistrés, avec leurs slices configurées. */
    List<DroneSubscriber> all();

    /** Le drone de cet IMSI ou SUPI, s'il est enregistré. */
    Optional<DroneSubscriber> find(String imsiOrSupi);

    /** Le catalogue des slices offertes, dans son ordre : la première présente chez un drone est sa slice par défaut. */
    List<SliceDefinition> sliceCatalog();

    /** Enregistre un drone sans slice. {@code msisdn} nul : valeur dérivée de l'IMSI. */
    DroneSubscriber register(String imsi, String msisdn);

    /** Retire un drone de l'enregistrement. */
    void unregister(String imsi);

    /** Remplace les slices configurées d'un drone ; elles doivent venir du catalogue. */
    DroneSubscriber saveSlices(String imsi, List<SliceDefinition> slices);
}
