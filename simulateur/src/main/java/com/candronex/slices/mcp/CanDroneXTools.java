package com.candronex.slices.mcp;

import com.candronex.slices.application.DroneOperations;
import com.candronex.slices.application.Views;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.util.List;
import java.util.Map;

/**
 * Façade MCP sur {@link DroneOperations} : les mêmes opérations que l'API REST, avec les mêmes refus.
 * En {@code response_format=json}, chaque outil renvoie exactement le JSON de l'opération REST correspondante.
 */
public class CanDroneXTools {

    private final DroneOperations operations;
    private final ObjectMapper json;

    public CanDroneXTools(DroneOperations operations, ObjectMapper json) {
        this.operations = operations;
        this.json = json;
    }

    // ------------------------------------------------------------------ 1. enregistrer

    @Tool(name = "drones_register", description = """
            1. Enregistre un drone, sans slice : seule son identité est écrite (config/drones.yaml).
            Rien n'est écrit dans Open5GS. REST : POST /drone. confirm=true est obligatoire.""")
    public String dronesRegister(
            @ToolParam(description = "IMSI de 15 chiffres, par exemple 208930000000102.") String imsi,
            @ToolParam(description = "MSISDN. Défaut : 0900 + 6 derniers chiffres de l'IMSI.", required = false) String msisdn,
            @ToolParam(description = "true seulement si l'utilisateur a demandé d'enregistrer ce drone.") boolean confirm,
            @ToolParam(description = "markdown (défaut) ou json.", required = false) String response_format) {
        McpPages.confirm(confirm, "Enregistrer le drone " + imsi + ".");
        Map<String, Object> drone = operations.registerDrone(imsi, msisdn);
        return McpPages.format(json, response_format, "Drone " + drone.get("imsi") + " enregistré, sans slice. "
                + "Étape suivante : slices_add.", drone);
    }

    @Tool(name = "drones_list", description = """
            Drones enregistrés, avec leurs slices. Lecture seule. REST : GET /drone.""")
    public String dronesList(
            @ToolParam(description = "Nombre de drones à sauter. Défaut 0.", required = false) Integer offset,
            @ToolParam(description = "Taille de page, de 1 à 100. Défaut 20.", required = false) Integer limit,
            @ToolParam(description = "markdown (défaut) ou json.", required = false) String response_format) {
        Views.Page page = operations.listDrones(offset, limit);
        String markdown = "## Drones (" + page.items().size() + "/" + page.total() + ")\n" + lines(page.items(),
                d -> "- " + d.get("imsi") + " : " + specifications(d));
        return McpPages.format(json, response_format, markdown, page.items());
    }

    @Tool(name = "drones_get", description = """
            Un drone, avec power (on/off) lu dans le simulateur. Lecture seule. REST : GET /drone/{imsi}.""")
    public String dronesGet(
            @ToolParam(description = "IMSI de 15 chiffres, ou SUPI.") String imsi,
            @ToolParam(description = "markdown (défaut) ou json.", required = false) String response_format) {
        Map<String, Object> drone = operations.getDrone(imsi);
        return McpPages.format(json, response_format, "Drone " + drone.get("imsi") + " : power " + drone.get("power")
                + ", slices " + specifications(drone) + ".", drone);
    }

    // ------------------------------------------------------------------ 2. créer une slice

    @Tool(name = "slices_add", description = """
            2. Crée UNE slice pour un drone enregistré : une spécification du catalogue (slices_list_catalog).
            L'abonnement Open5GS est réécrit avec toutes les slices du drone. N'ouvre aucune session.
            REST : POST /slice. confirm=true est obligatoire.""")
    public String slicesAdd(
            @ToolParam(description = "IMSI du drone.") String imsi,
            @ToolParam(description = "Nom ou DNN d'une spécification du catalogue, par exemple imagerie.") String slice,
            @ToolParam(description = "true seulement si l'utilisateur a demandé de créer cette slice.") boolean confirm,
            @ToolParam(description = "markdown (défaut) ou json.", required = false) String response_format) {
        McpPages.confirm(confirm, "Créer la slice " + slice + " pour " + imsi + ".");
        Map<String, Object> created = operations.createSlice(imsi, slice);
        return McpPages.format(json, response_format, "Slice " + created.get("sliceSpecification") + " créée pour "
                + created.get("drone") + " (id " + created.get("id") + "), état inactive.", created);
    }

    // ------------------------------------------------------------------ 3 et 7. START / STOP

    @Tool(name = "ueransim_start_drone", description = """
            3. START : allume le drone sur le gNB partagé. Il ouvre lui-même ses sessions : suivre avec
            slices_list_active ou events_list_recent. Refusé sans slice. REST : PATCH /drone/{imsi}
            {"power":"on"}. confirm=true est obligatoire.""")
    public String ueransimStartDrone(
            @ToolParam(description = "IMSI du drone.") String imsi,
            @ToolParam(description = "true seulement si l'utilisateur a demandé d'allumer ce drone.") boolean confirm,
            @ToolParam(description = "markdown (défaut) ou json.", required = false) String response_format) {
        McpPages.confirm(confirm, "Allumer le drone " + imsi + ".");
        DroneOperations.Outcome outcome = operations.setPower(imsi, "on");
        return McpPages.format(json, response_format, outcome.changed()
                ? "Drone " + imsi + " allumé : il ouvre ses sessions. Suivre avec slices_list_active ou events_list_recent."
                : "Drone " + imsi + " déjà allumé : rien n'a été fait.", outcome.view());
    }

    @Tool(name = "ueransim_release_drone", description = """
            7. STOP : le drone se désenregistre, le réseau ferme ses sessions. Ses slices et son abonnement
            restent. REST : PATCH /drone/{imsi} {"power":"off"}. confirm=true est obligatoire.""")
    public String ueransimReleaseDrone(
            @ToolParam(description = "IMSI du drone.") String imsi,
            @ToolParam(description = "true seulement si l'utilisateur a demandé d'éteindre ce drone.") boolean confirm,
            @ToolParam(description = "markdown (défaut) ou json.", required = false) String response_format) {
        McpPages.confirm(confirm, "Éteindre le drone " + imsi + ".");
        DroneOperations.Outcome outcome = operations.setPower(imsi, "off");
        return McpPages.format(json, response_format, outcome.changed()
                ? "Drone " + imsi + " éteint : le réseau ferme ses sessions."
                : "Drone " + imsi + " déjà éteint : rien n'a été fait.", outcome.view());
    }

    // ------------------------------------------------------------------ 4 et 5. observer

    @Tool(name = "slices_list_active", description = """
            4. Slices de la flotte selon leur état : active quand la session PDU est ouverte, avec une adresse.
            Défaut state=active ; state=inactive ou state=all pour les autres. Lecture seule.
            REST : GET /slice?state=active&drone=….""")
    public String slicesListActive(
            @ToolParam(description = "active (défaut), inactive ou all.", required = false) String state,
            @ToolParam(description = "IMSI pour un seul drone. Vide pour toute la flotte.", required = false) String imsi,
            @ToolParam(description = "Nom ou DNN de spécification pour filtrer.", required = false) String slice,
            @ToolParam(description = "Nombre de slices à sauter. Défaut 0.", required = false) Integer offset,
            @ToolParam(description = "Taille de page, de 1 à 100. Défaut 20.", required = false) Integer limit,
            @ToolParam(description = "markdown (défaut) ou json.", required = false) String response_format) {
        String filter = state == null || state.isBlank() ? "active" : state.equals("all") ? null : state;
        Views.Page page = operations.listSlices(filter, imsi, slice, offset, limit);
        String markdown = "## Slices " + (filter == null ? "" : filter + " ") + "(" + page.items().size() + "/"
                + page.total() + ")\n" + lines(page.items(), s -> "- " + s.get("drone") + " " + s.get("sliceSpecification")
                + " (" + s.get("dnn") + ") " + s.get("state") + (s.get("address") == null ? "" : " " + s.get("address"))
                + " — id " + s.get("id"));
        return McpPages.format(json, response_format, page.items().isEmpty() ? "Aucune slice." : markdown, page.items());
    }

    @Tool(name = "slices_get", description = """
            Une slice, par son id ou par imsi + slice. Lecture seule. REST : GET /slice/{id}.""")
    public String slicesGet(
            @ToolParam(description = "Identifiant de la slice. Sinon donner imsi et slice.", required = false) String slice_id,
            @ToolParam(description = "IMSI du drone.", required = false) String imsi,
            @ToolParam(description = "Nom ou DNN de la spécification.", required = false) String slice,
            @ToolParam(description = "markdown (défaut) ou json.", required = false) String response_format) {
        Map<String, Object> view = operations.getSlice(ref(slice_id, imsi, slice));
        return McpPages.format(json, response_format, "Slice " + view.get("sliceSpecification") + " de " + view.get("drone")
                + " : " + view.get("state") + (view.get("address") == null ? "" : " " + view.get("address")) + ".", view);
    }

    @Tool(name = "events_list_recent", description = """
            5. Derniers événements de la sonde de sessions (journal du SMF), du plus récent au plus ancien :
            PDU_SES_EST, PDU_SES_REL, DRONE_ACTIVATED, DRONE_DEACTIVATED. Lecture seule.
            REST : GET /event?drone=…&limit=….""")
    public String eventsListRecent(
            @ToolParam(description = "IMSI pour un seul drone. Vide pour tous.", required = false) String imsi,
            @ToolParam(description = "Nombre d'événements, de 1 à 200. Défaut 20.", required = false) Integer limit,
            @ToolParam(description = "markdown (défaut) ou json.", required = false) String response_format) {
        List<Map<String, Object>> events = operations.events(imsi, limit);
        String markdown = events.isEmpty()
                ? "Aucun événement."
                : "## Événements (" + events.size() + ")\n" + lines(events, e -> "- " + e.getOrDefault("timeStamp", "?")
                + " " + e.get("event") + " " + e.get("supi") + (e.get("dnn") == null ? "" : " " + e.get("dnn"))
                + (e.get("ueIpv4Addr") == null ? "" : " " + e.get("ueIpv4Addr")));
        return McpPages.format(json, response_format, markdown, events);
    }

    // ------------------------------------------------------------------ 6. modifier à chaud

    @Tool(name = "ueransim_replace_sessions", description = """
            6. Ouvre (state=active) ou ferme (state=inactive) la session d'UNE slice d'un drone allumé ;
            ses autres sessions restent. Slice désignée par slice_id, ou par imsi + slice.
            REST : PATCH /slice/{id} {"state":"active|inactive"}. confirm=true est obligatoire.""")
    public String ueransimReplaceSessions(
            @ToolParam(description = "Identifiant de la slice. Sinon donner imsi et slice.", required = false) String slice_id,
            @ToolParam(description = "IMSI du drone.", required = false) String imsi,
            @ToolParam(description = "Nom ou DNN de la spécification.", required = false) String slice,
            @ToolParam(description = "active pour ouvrir la session, inactive pour la fermer.") String state,
            @ToolParam(description = "true seulement si l'utilisateur a demandé ce changement.") boolean confirm,
            @ToolParam(description = "markdown (défaut) ou json.", required = false) String response_format) {
        McpPages.confirm(confirm, "Passer la slice à l'état " + state + ".");
        DroneOperations.Outcome outcome = operations.setSliceState(ref(slice_id, imsi, slice), state);
        Map<String, Object> view = outcome.view();
        String markdown = !outcome.changed()
                ? "La slice " + view.get("sliceSpecification") + " de " + view.get("drone") + " est déjà " + state + "."
                : state.equals("active")
                ? "Session " + view.get("dnn") + " ouverte pour " + view.get("drone") + " : " + view.get("address") + "."
                : "Fermeture de la session " + view.get("dnn") + " demandée pour " + view.get("drone") + ".";
        return McpPages.format(json, response_format, markdown, view);
    }

    // ------------------------------------------------------------------ 8 et 9. démonter

    @Tool(name = "slices_remove", description = """
            8. Supprime UNE slice dont la session est fermée. L'abonnement Open5GS est réécrit sans elle ;
            s'il n'en reste aucune, l'abonné quitte Open5GS et le drone reste enregistré.
            REST : DELETE /slice/{id}. confirm=true est obligatoire.""")
    public String slicesRemove(
            @ToolParam(description = "Identifiant de la slice. Sinon donner imsi et slice.", required = false) String slice_id,
            @ToolParam(description = "IMSI du drone.", required = false) String imsi,
            @ToolParam(description = "Nom ou DNN de la spécification.", required = false) String slice,
            @ToolParam(description = "true seulement si l'utilisateur a demandé de supprimer cette slice.") boolean confirm,
            @ToolParam(description = "markdown (défaut) ou json.", required = false) String response_format) {
        McpPages.confirm(confirm, "Supprimer la slice.");
        DroneOperations.SliceRef ref = ref(slice_id, imsi, slice);
        operations.deleteSlice(ref);
        Map<String, Object> body = Map.of("id", ref.id(), "drone", ref.drone().imsi(),
                "sliceSpecification", ref.slice().name(), "deleted", true);
        return McpPages.format(json, response_format, "Slice " + ref.slice().name() + " supprimée de "
                + ref.drone().imsi() + ".", body);
    }

    @Tool(name = "drones_unregister", description = """
            9. Désenregistre un drone qui n'a plus de slice. REST : DELETE /drone/{imsi}.
            confirm=true est obligatoire.""")
    public String dronesUnregister(
            @ToolParam(description = "IMSI du drone.") String imsi,
            @ToolParam(description = "true seulement si l'utilisateur a demandé de désenregistrer ce drone.") boolean confirm,
            @ToolParam(description = "markdown (défaut) ou json.", required = false) String response_format) {
        McpPages.confirm(confirm, "Désenregistrer le drone " + imsi + ".");
        operations.unregisterDrone(imsi);
        return McpPages.format(json, response_format, "Drone " + imsi + " désenregistré.",
                Map.of("id", imsi, "unregistered", true));
    }

    // ------------------------------------------------------------------ catalogue

    @Tool(name = "slices_list_catalog", description = """
            Spécifications de slice que slices_add accepte (config/slices.yaml). Lecture seule.
            REST : GET /sliceSpecification.""")
    public String slicesListCatalog(
            @ToolParam(description = "markdown (défaut) ou json.", required = false) String response_format) {
        Views.Page page = operations.catalog(null, 100);
        String markdown = "## Catalogue des slices\n" + lines(page.items(), s -> "- " + s.get("name") + " : " + s.get("dnn")
                + ", SST " + s.get("sst") + ", SD " + s.get("sd") + ", 5QI " + s.get("fiveQi"));
        return McpPages.format(json, response_format, markdown, page.items());
    }

    // ------------------------------------------------------------------ utilitaires

    private DroneOperations.SliceRef ref(String sliceId, String imsi, String slice) {
        if (sliceId != null && !sliceId.isBlank()) {
            return operations.slice(sliceId);
        }
        if (imsi == null || imsi.isBlank() || slice == null || slice.isBlank()) {
            throw new IllegalArgumentException("Désigner la slice par slice_id, ou par imsi et slice.");
        }
        return operations.slice(imsi, slice);
    }

    @SuppressWarnings("unchecked")
    private static String specifications(Map<String, Object> drone) {
        List<Map<String, Object>> refs = (List<Map<String, Object>>) drone.get("slice");
        return refs.isEmpty() ? "aucune" : String.join(", ", refs.stream()
                .map(r -> String.valueOf(r.get("sliceSpecification"))).toList());
    }

    private static String lines(List<Map<String, Object>> items, java.util.function.Function<Map<String, Object>, String> line) {
        return String.join("\n", items.stream().map(line).toList());
    }
}
