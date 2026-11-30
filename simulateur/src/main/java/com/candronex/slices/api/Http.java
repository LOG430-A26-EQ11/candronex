package com.candronex.slices.api;

import com.candronex.slices.application.DroneOperations;
import com.candronex.slices.application.Views;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;

/** Conventions HTTP communes aux façades REST (TMF630). */
final class Http {

    static final String MERGE_PATCH = "application/merge-patch+json";

    private Http() {
    }

    /** Une collection : un tableau, avec {@code X-Total-Count} et {@code X-Result-Count}. */
    static ResponseEntity<List<Map<String, Object>>> page(Views.Page page) {
        return ResponseEntity.ok()
                .header("X-Total-Count", String.valueOf(page.total()))
                .header("X-Result-Count", String.valueOf(page.items().size()))
                .body(page.items());
    }

    /** 202 si le changement est demandé, 200 si la ressource y était déjà. */
    static ResponseEntity<Map<String, Object>> outcome(DroneOperations.Outcome outcome) {
        return outcome.changed() ? ResponseEntity.accepted().body(outcome.view()) : ResponseEntity.ok(outcome.view());
    }

    static String text(Map<String, Object> body, String field) {
        Object value = body == null ? null : body.get(field);
        if (!(value instanceof String text) || text.isBlank()) {
            throw new IllegalArgumentException(field + " est requis.");
        }
        return text;
    }

    static String optionalText(Map<String, Object> body, String field) {
        Object value = body == null ? null : body.get(field);
        return value == null ? null : value.toString();
    }

    /** Un merge-patch de cette API porte exactement un champ modifiable. */
    static String singleField(Map<String, Object> patch, String allowed, List<String> values) {
        if (patch == null || patch.isEmpty()) {
            throw new IllegalArgumentException("Corps vide. Envoyer {\"" + allowed + "\": " + values + "}.");
        }
        if (patch.size() != 1 || !patch.containsKey(allowed)) {
            throw new IllegalArgumentException("Seul le champ « " + allowed + " » est modifiable, et un seul changement "
                    + "par requête. Champs reçus : " + patch.keySet() + ".");
        }
        Object value = patch.get(allowed);
        if (!(value instanceof String text) || !values.contains(text)) {
            throw new IllegalArgumentException("« " + allowed + " » doit valoir " + values + " : " + value);
        }
        return text;
    }
}
