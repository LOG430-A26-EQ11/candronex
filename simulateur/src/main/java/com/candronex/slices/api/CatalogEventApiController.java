package com.candronex.slices.api;

import com.candronex.slices.application.DroneOperations;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Lecture seule, sur {@link DroneOperations}.
 * <pre>
 *   GET /sliceSpecification          slices_list_catalog  200
 *   GET /event?drone=…&limit=…       events_list_recent   200 / 503
 * </pre>
 */
@Profile("api")
@RestController
public class CatalogEventApiController {

    private final DroneOperations operations;

    public CatalogEventApiController(DroneOperations operations) {
        this.operations = operations;
    }

    @GetMapping("/sliceSpecification")
    public ResponseEntity<List<Map<String, Object>>> specifications(@RequestParam(required = false) Integer offset,
                                                                    @RequestParam(required = false) Integer limit) {
        return Http.page(operations.catalog(offset, limit));
    }

    @GetMapping("/event")
    public ResponseEntity<List<Map<String, Object>>> events(@RequestParam(required = false) String drone,
                                                            @RequestParam(required = false) Integer limit) {
        List<Map<String, Object>> events = operations.events(drone, limit);
        return ResponseEntity.ok().header("X-Result-Count", String.valueOf(events.size())).body(events);
    }
}
