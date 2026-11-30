package com.candronex.slices.application;

import com.candronex.slices.domain.DroneSubscriber;
import com.candronex.slices.domain.SliceDefinition;
import com.candronex.slices.port.DroneRepository;
import com.candronex.slices.port.NetworkPort;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Ajout et retrait d'une slice du catalogue, une à la fois, pour un drone enregistré.
 * L'abonnement est écrit d'abord ({@link NetworkPort}) : s'il échoue, la configuration
 * ({@link DroneRepository}) n'est pas modifiée.
 */
class SliceConfiguration {

    private final DroneRepository drones;
    private final NetworkPort network;

    SliceConfiguration(DroneRepository drones, NetworkPort network) {
        this.drones = drones;
        this.network = network;
    }

    /** Résultat d'un ajout ou d'un retrait : le drone tel qu'il est maintenant, et s'il a changé. */
    record Change(DroneSubscriber drone, SliceDefinition slice, boolean changed) {
    }

    /** Ajoute une slice du catalogue (nom ou DNN). Sans effet si le drone l'a déjà. */
    Change add(DroneSubscriber drone, String specification) {
        SliceDefinition slice = catalogSlice(specification);
        if (drone.slices().stream().anyMatch(s -> s.name().equals(slice.name()))) {
            return new Change(drone, slice, false);
        }
        List<SliceDefinition> ordered = new ArrayList<>();
        for (SliceDefinition candidate : drones.sliceCatalog()) {
            if (candidate.name().equals(slice.name())
                    || drone.slices().stream().anyMatch(s -> s.name().equals(candidate.name()))) {
                ordered.add(candidate);
            }
        }
        network.provision(drone.withSlices(ordered), ordered);
        return new Change(drones.saveSlices(drone.imsi(), ordered), slice, true);
    }

    /**
     * Retire une slice (nom ou DNN). S'il n'en reste aucune, l'abonné est supprimé du cœur ;
     * le drone reste enregistré. Sans effet si le drone n'a pas cette slice.
     */
    Change remove(DroneSubscriber drone, String specification) {
        SliceDefinition removed = drone.slices().stream()
                .filter(candidate -> same(candidate, specification))
                .findFirst()
                .orElse(null);
        if (removed == null) {
            return new Change(drone, null, false);
        }
        List<SliceDefinition> remaining = drone.slices().stream()
                .filter(candidate -> !candidate.name().equals(removed.name()))
                .toList();
        if (remaining.isEmpty()) {
            network.deprovision(drone);
        } else {
            network.provision(drone.withSlices(remaining), remaining);
        }
        return new Change(drones.saveSlices(drone.imsi(), remaining), removed, true);
    }

    private SliceDefinition catalogSlice(String key) {
        List<SliceDefinition> catalog = drones.sliceCatalog();
        return catalog.stream()
                .filter(slice -> same(slice, key))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Slice « " + key + " » absente du catalogue. "
                        + "Valeurs acceptées : " + catalog.stream().map(s -> s.name() + "/" + s.dnn()).toList() + "."));
    }

    static boolean same(SliceDefinition slice, String key) {
        String normalized = key == null ? "" : key.toLowerCase(Locale.ROOT);
        return slice.name().toLowerCase(Locale.ROOT).equals(normalized)
                || slice.dnn().toLowerCase(Locale.ROOT).equals(normalized);
    }
}
