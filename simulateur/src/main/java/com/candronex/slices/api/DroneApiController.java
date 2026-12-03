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
 * Façade REST du drone sur {@link DroneOperations}.
 * <pre>
 *   POST   /drone          {"imsi":"…"}        drones_register        201 / 409
 *   GET    /drone, /drone/{imsi}                drones_list, drones_get 200 / 404
 *   PATCH  /drone/{imsi}   {"power":"on"}      ueransim_start_drone   202 / 200 / 409
 *   PATCH  /drone/{imsi}   {"power":"off"}     ueransim_release_drone 202 / 200
 *   DELETE /drone/{imsi}                        drones_unregister      204 / 409
 * </pre>
 */
@Profile("api")
@RestController
@RequestMapping("/drone")
public class DroneApiController {

    private final DroneOperations operations;

    public DroneApiController(DroneOperations operations) {
        this.operations = operations;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> register(@RequestBody(required = false) Map<String, Object> body) {
        Map<String, Object> drone = operations.registerDrone(Http.text(body, "imsi"), Http.optionalText(body, "msisdn"));
        return ResponseEntity.created(URI.create(String.valueOf(drone.get("href")))).body(drone);
    }

    @GetMapping
    public ResponseEntity<List<Map<String, Object>>> list(@RequestParam(required = false) Integer offset,
                                                          @RequestParam(required = false) Integer limit) {
        return Http.page(operations.listDrones(offset, limit));
    }

    @GetMapping("/{imsi}")
    public Map<String, Object> read(@PathVariable String imsi) {
        return operations.getDrone(imsi);
    }

    @PatchMapping(path = "/{imsi}", consumes = Http.MERGE_PATCH)
    public ResponseEntity<Map<String, Object>> patch(@PathVariable String imsi,
                                                     @RequestBody(required = false) Map<String, Object> patch) {
        String power = Http.singleField(patch, "power", List.of("on", "off"));
        return Http.outcome(operations.setPower(imsi, power));
    }

    @DeleteMapping("/{imsi}")
    public ResponseEntity<Void> unregister(@PathVariable String imsi) {
        operations.unregisterDrone(imsi);
        return ResponseEntity.noContent().build();
    }
}
