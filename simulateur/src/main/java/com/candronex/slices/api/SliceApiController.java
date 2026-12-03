package com.candronex.slices.api;

import com.candronex.slices.application.DroneOperations;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.Map;

/**
 * Façade REST de la slice sur {@link DroneOperations}.
 * <pre>
 *   POST   /slice   {"drone":"…","sliceSpecification":"…"}  slices_add                201 / 409
 *   GET    /slice?state=active&drone=…                       slices_list_active        200
 *   GET    /slice/{id}                                       slices_get                200 / 404
 *   PATCH  /slice/{id}   {"state":"active|inactive"}         ueransim_replace_sessions 200 / 202 / 409
 *   DELETE /slice/{id}                                       slices_remove             204 / 409
 * </pre>
 */
@Profile("api")
@RestController
@RequestMapping("/slice")
public class SliceApiController {

    private final DroneOperations operations;

    public SliceApiController(DroneOperations operations) {
        this.operations = operations;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> create(@RequestBody(required = false) Map<String, Object> body) {
        Map<String, Object> slice = operations.createSlice(Http.text(body, "drone"), Http.text(body, "sliceSpecification"));
        return ResponseEntity.created(URI.create(String.valueOf(slice.get("href")))).body(slice);
    }

    @GetMapping
    public ResponseEntity<List<Map<String, Object>>> list(@RequestParam(required = false) String state,
                                                          @RequestParam(required = false) String drone,
                                                          @RequestParam(required = false) String sliceSpecification,
                                                          @RequestParam(required = false) Integer offset,
                                                          @RequestParam(required = false) Integer limit) {
        return Http.page(operations.listSlices(state, drone, sliceSpecification, offset, limit));
    }

    @GetMapping("/{id}")
    public Map<String, Object> read(@PathVariable String id) {
        return operations.getSlice(operations.slice(id));
    }

    /** L'ouverture est confirmée par le réseau (200) ; la fermeture est demandée au drone (202). */
    @PatchMapping(path = "/{id}", consumes = Http.MERGE_PATCH)
    public ResponseEntity<Map<String, Object>> patch(@PathVariable String id,
                                                     @RequestBody(required = false) Map<String, Object> patch) {
        String state = Http.singleField(patch, "state", List.of("active", "inactive"));
        DroneOperations.Outcome outcome = operations.setSliceState(operations.slice(id), state);
        boolean accepted = outcome.changed() && state.equals("inactive");
        return accepted ? ResponseEntity.accepted().body(outcome.view()) : ResponseEntity.ok(outcome.view());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id) {
        operations.deleteSlice(operations.slice(id));
        return ResponseEntity.noContent().build();
    }
}
