package com.candronex.slices.application;

import com.candronex.slices.adapter.open5gs.Open5GsProperties;
import com.candronex.slices.domain.DroneSubscriber;
import com.candronex.slices.domain.SliceDefinition;
import com.candronex.slices.domain.SliceSession;
import com.candronex.slices.port.DroneRepository;
import com.candronex.slices.port.EventPort;
import com.candronex.slices.port.NetworkPort;
import com.candronex.slices.port.RadioPort;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Le service unique de CanDroneX : chaque opération du cycle de vie d'un drone, avec ses règles.
 * Les outils MCP et l'API REST n'en sont que deux façades : mêmes opérations, mêmes refus, même JSON.
 * <pre>
 *   1 enregistrer        registerDrone         POST   /drone
 *   2 créer une slice    createSlice           POST   /slice
 *   3 START              setPower(on)          PATCH  /drone/{imsi}  {"power":"on"}
 *   4 observer           listSlices            GET    /slice?state=active
 *   5 observer           events                GET    /event
 *   6 modifier à chaud   setSliceState         PATCH  /slice/{id}    {"state":"active|inactive"}
 *   7 STOP               setPower(off)         PATCH  /drone/{imsi}  {"power":"off"}
 *   8 démonter           deleteSlice           DELETE /slice/{id}
 *   9 démonter           unregisterDrone       DELETE /drone/{imsi}
 *   - lire               listDrones, getDrone, getSlice, catalog
 * </pre>
 * Le service ne connaît que des ports : {@link DroneRepository} (drones et catalogue), {@link NetworkPort}
 * (abonnement, Open5GS), {@link RadioPort} (sessions, UERANSIM) et {@link EventPort} (événements, la sonde).
 * Les façades MCP, REST et la ligne de commande l'appellent ; elles n'ont aucune règle métier.
 */
@Service
public class DroneOperations {

    private final DroneRepository catalog;
    private final NetworkPort network;
    private final RadioPort radio;
    private final EventPort events;
    private final Open5GsProperties open5gs;
    private final SliceConfiguration configuration;

    public DroneOperations(DroneRepository catalog, NetworkPort network, RadioPort radio, EventPort events,
                           Open5GsProperties open5gs) {
        this.catalog = catalog;
        this.network = network;
        this.radio = radio;
        this.events = events;
        this.open5gs = open5gs;
        this.configuration = new SliceConfiguration(catalog, network);
    }

    /** Résultat d'un changement d'état : {@code changed} faux si la ressource y était déjà. */
    public record Outcome(Map<String, Object> view, boolean changed) {
    }

    // ------------------------------------------------------------------ drone

    /** 1. Enregistre un drone, sans slice. Rien n'est écrit dans Open5GS. */
    public Map<String, Object> registerDrone(String imsi, String msisdn) {
        if (imsi == null || imsi.isBlank()) {
            throw new IllegalArgumentException("imsi est requis, par exemple 208930000000102.");
        }
        if (catalog.find(imsi).isPresent()) {
            throw OperationException.conflict("Le drone " + imsi + " est déjà enregistré.");
        }
        DroneSubscriber drone = catalog.register(imsi, msisdn);
        return Views.drone(drone, "off");
    }

    public Views.Page listDrones(Integer offset, Integer limit) {
        return Views.page(catalog.all().stream().map(drone -> Views.drone(drone, null)).toList(), offset, limit);
    }

    public Map<String, Object> getDrone(String imsi) {
        DroneSubscriber drone = requireDrone(imsi);
        return Views.drone(drone, powerOf(drone));
    }

    /**
     * 3 et 7. START ({@code on}) ou STOP ({@code off}). Le drone ouvre ou ferme lui-même ses sessions :
     * le résultat se lit ensuite avec {@link #listSlices} ou {@link #events}.
     */
    public Outcome setPower(String imsi, String power) {
        DroneSubscriber drone = requireDrone(imsi);
        if (!"on".equals(power) && !"off".equals(power)) {
            throw new IllegalArgumentException("power doit valoir on ou off : " + power);
        }
        if (power.equals("on") == radio.powered(drone)) {
            return new Outcome(Views.drone(drone, power), false);
        }
        if (power.equals("on")) {
            if (!drone.configured()) {
                throw OperationException.conflict("Le drone " + drone.imsi() + " n'a aucune slice. "
                        + "En créer une d'abord (slices_add, POST /slice).");
            }
            if (network.subscribedSlices(drone).isEmpty()) {
                throw OperationException.conflict("Aucun abonnement Open5GS pour " + drone.supi()
                        + " : l'AMF refuserait le drone. Supprimer puis recréer ses slices pour réécrire l'abonnement.");
            }
            radio.start(drone, catalog.all(), open5gs.plmnId());
        } else {
            radio.release(drone);
        }
        return new Outcome(Views.drone(drone, power), true);
    }

    /** 9. Désenregistre un drone qui n'a plus de slice. */
    public void unregisterDrone(String imsi) {
        DroneSubscriber drone = requireDrone(imsi);
        if (drone.configured()) {
            throw OperationException.conflict("Le drone " + drone.imsi() + " a encore des slices "
                    + drone.slices().stream().map(SliceDefinition::name).toList() + " : les supprimer d'abord.");
        }
        catalog.unregister(drone.imsi());
    }

    // ------------------------------------------------------------------ slice

    /** Une slice désignée par son identifiant, ou par son drone et sa spécification (nom ou DNN). */
    public record SliceRef(DroneSubscriber drone, SliceDefinition slice) {
        public String id() {
            return Views.sliceId(drone, slice);
        }
    }

    public SliceRef slice(String id) {
        for (DroneSubscriber drone : catalog.all()) {
            for (SliceDefinition slice : drone.slices()) {
                if (Views.sliceId(drone, slice).equals(id)) {
                    return new SliceRef(drone, slice);
                }
            }
        }
        throw OperationException.notFound("Aucune slice n'a l'identifiant " + id + ".");
    }

    public SliceRef slice(String imsi, String specification) {
        DroneSubscriber drone = requireDrone(imsi);
        return drone.slices().stream()
                .filter(s -> SliceConfiguration.same(s, specification))
                .findFirst()
                .map(s -> new SliceRef(drone, s))
                .orElseThrow(() -> OperationException.notFound("Le drone " + drone.imsi() + " n'a pas la slice "
                        + specification + ". Slices du drone : "
                        + drone.slices().stream().map(SliceDefinition::name).toList() + "."));
    }

    /** 2. Crée une slice : une spécification du catalogue affectée au drone. L'abonnement Open5GS est réécrit. */
    public Map<String, Object> createSlice(String imsi, String specification) {
        if (imsi == null || imsi.isBlank() || specification == null || specification.isBlank()) {
            throw new IllegalArgumentException("drone et sliceSpecification sont requis, "
                    + "par exemple 208930000000102 et imagerie.");
        }
        DroneSubscriber drone = catalog.find(imsi).orElseThrow(() -> new IllegalArgumentException(
                "Le drone " + imsi + " n'est pas enregistré : l'enregistrer d'abord (drones_register, POST /drone)."));
        SliceConfiguration.Change change = configuration.add(drone, specification);
        if (!change.changed()) {
            throw OperationException.conflict("Le drone " + drone.imsi() + " a déjà la slice " + change.slice().name()
                    + " (" + Views.sliceId(drone, change.slice()) + ").");
        }
        return Views.slice(change.drone(), change.slice(), null);
    }

    /** 4. Slices de la flotte, filtrées par état ({@code active}, {@code inactive} ou nul), drone et spécification. */
    public Views.Page listSlices(String state, String imsi, String specification, Integer offset, Integer limit) {
        if (state != null && !state.equals("active") && !state.equals("inactive")) {
            throw new IllegalArgumentException("state doit valoir active ou inactive : " + state);
        }
        List<DroneSubscriber> drones = imsi == null || imsi.isBlank()
                ? catalog.all()
                : catalog.find(imsi).map(List::of).orElse(List.of());
        List<Map<String, Object>> all = new ArrayList<>();
        for (DroneSubscriber drone : drones) {
            if (!drone.configured()) {
                continue;
            }
            List<SliceSession> sessions = sessions(drone);
            for (SliceDefinition slice : drone.slices()) {
                if (specification != null && !specification.isBlank() && !SliceConfiguration.same(slice, specification)) {
                    continue;
                }
                Map<String, Object> view = Views.slice(drone, slice, session(sessions, slice));
                if (state == null || state.equals(view.get("state"))) {
                    all.add(view);
                }
            }
        }
        return Views.page(all, offset, limit);
    }

    public Map<String, Object> getSlice(SliceRef ref) {
        return Views.slice(ref.drone(), ref.slice(), session(sessions(ref.drone()), ref.slice()));
    }

    /**
     * 6. Ouvre ({@code active}) ou ferme ({@code inactive}) la session de cette slice, à chaud ; les autres
     * sessions du drone restent. L'ouverture attend la confirmation du réseau, la fermeture est demandée au drone.
     */
    public Outcome setSliceState(SliceRef ref, String state) {
        if (!"active".equals(state) && !"inactive".equals(state)) {
            throw new IllegalArgumentException("state doit valoir active ou inactive : " + state);
        }
        SliceSession current = session(sessions(ref.drone()), ref.slice());
        boolean active = current != null && current.active();
        if (state.equals("active") == active) {
            return new Outcome(Views.slice(ref.drone(), ref.slice(), current), false);
        }
        if (!radio.powered(ref.drone())) {
            throw OperationException.conflict("Le drone " + ref.drone().imsi() + " est éteint. L'allumer d'abord "
                    + "(ueransim_start_drone, PATCH /drone/" + ref.drone().imsi() + " {\"power\":\"on\"}).");
        }
        if (state.equals("active")) {
            try {
                radio.addSession(ref.drone(), ref.slice());
            } catch (IllegalStateException refused) {
                throw OperationException.conflict(refused.getMessage());
            }
            return new Outcome(getSlice(ref), true);
        }
        radio.closeSession(ref.drone(), ref.slice());
        return new Outcome(Views.slice(ref.drone(), ref.slice(), null), true);
    }

    /** 8. Supprime une slice dont la session est fermée. S'il n'en reste aucune, l'abonné quitte Open5GS. */
    public void deleteSlice(SliceRef ref) {
        SliceSession current = session(sessions(ref.drone()), ref.slice());
        if (current != null && current.active()) {
            throw OperationException.conflict("La slice " + ref.slice().name() + " de " + ref.drone().imsi()
                    + " a une session ouverte : la fermer d'abord (state inactive).");
        }
        configuration.remove(ref.drone(), ref.slice().name());
    }

    // ------------------------------------------------------------------ catalogue et événements

    public Views.Page catalog(Integer offset, Integer limit) {
        return Views.page(catalog.sliceCatalog().stream().map(Views::specification).toList(), offset, limit);
    }

    /** 5. Derniers événements de la sonde de sessions, du plus récent au plus ancien. */
    public List<Map<String, Object>> events(String imsi, Integer limit) {
        int size = limit == null ? 20 : limit;
        if (size < 1 || size > 200) {
            throw new IllegalArgumentException("limit doit être entre 1 et 200.");
        }
        String supi = null;
        if (imsi != null && !imsi.isBlank()) {
            supi = imsi.startsWith("imsi-") ? imsi : "imsi-" + imsi;
        }
        try {
            return events.recentEvents(supi, size);
        } catch (EventPort.UnavailableException e) {
            throw OperationException.unavailable(e.getMessage());
        }
    }

    // ------------------------------------------------------------------ utilitaires

    private DroneSubscriber requireDrone(String imsi) {
        return catalog.find(imsi).orElseThrow(() ->
                OperationException.notFound("Aucun drone enregistré n'a l'IMSI " + imsi + "."));
    }

    private String powerOf(DroneSubscriber drone) {
        try {
            return radio.powered(drone) ? "on" : "off";
        } catch (RuntimeException e) {
            return "unknown";
        }
    }

    /** Sessions lues dans le simulateur ; un drone éteint n'en a aucune. */
    private List<SliceSession> sessions(DroneSubscriber drone) {
        try {
            return radio.activeSlices(drone);
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private static SliceSession session(List<SliceSession> sessions, SliceDefinition slice) {
        return sessions.stream().filter(s -> s.dnn().equalsIgnoreCase(slice.dnn())).findFirst().orElse(null);
    }
}
