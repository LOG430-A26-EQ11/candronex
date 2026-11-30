package com.candronex.slices.adapter.open5gs;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Client HTTP de la WebUI Open5GS.
 * <ul>
 *   <li>GET /api/auth/csrf puis POST /api/auth/login (cookie de session)</li>
 *   <li>GET /api/auth/session → jeton Bearer</li>
 *   <li>/api/db/Subscriber : GET, POST, PUT, DELETE (l'identifiant est l'IMSI)</li>
 * </ul>
 */
@Component
public class Open5GsWebUiClient {

    private static final Logger log = LoggerFactory.getLogger(Open5GsWebUiClient.class);

    private final RestClient http;
    private final Open5GsProperties props;
    private final Map<String, String> cookies = new LinkedHashMap<>();
    private String csrf;
    private String token;

    public Open5GsWebUiClient(RestClient.Builder builder, Open5GsProperties props) {
        this.props = props;
        this.http = builder
                .baseUrl(props.baseUrl())
                .requestInterceptor((request, body, execution) -> {
                    if (!cookies.isEmpty()) {
                        request.getHeaders().set(HttpHeaders.COOKIE, cookieHeader());
                    }
                    var response = execution.execute(request, body);
                    remember(response.getHeaders().get(HttpHeaders.SET_COOKIE));
                    return response;
                })
                .build();
    }

    public void createSubscriber(Map<String, Object> document) {
        withAuth(t -> {
            refreshCsrf();
            return http.post()
                    .uri("/api/db/Subscriber")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + t)
                    .header("x-csrf-token", csrf)
                    .body(document)
                    .retrieve()
                    .toBodilessEntity();
        });
    }

    public void replaceSubscriber(String id, Map<String, Object> document) {
        withAuth(t -> {
            refreshCsrf();
            return http.put()
                    .uri("/api/db/Subscriber/{imsi}", id)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + t)
                    .header("x-csrf-token", csrf)
                    .body(document)
                    .retrieve()
                    .toBodilessEntity();
        });
    }

    public void deleteSubscriber(String id) {
        withAuth(t -> {
            refreshCsrf();
            return http.delete()
                    .uri("/api/db/Subscriber/{imsi}", id)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + t)
                    .header("x-csrf-token", csrf)
                    .retrieve()
                    .toBodilessEntity();
        });
    }

    /** Le jeton CSRF change après le login et après chaque lecture. */
    @SuppressWarnings("unchecked")
    private void refreshCsrf() {
        Map<String, Object> body = http.get().uri("/api/auth/csrf").retrieve().body(Map.class);
        csrf = body == null ? null : String.valueOf(body.get("csrfToken"));
        if (csrf == null || csrf.isBlank() || "null".equals(csrf)) {
            throw new IllegalStateException("La WebUI Open5GS n'a pas renvoyé de jeton CSRF");
        }
    }

    /** {@code null} si aucun abonné n'a cet IMSI. */
    @SuppressWarnings("unchecked")
    public Map<String, Object> findByImsi(String imsi) {
        try {
            return withAuth(t -> http.get()
                    .uri("/api/db/Subscriber/{imsi}", imsi)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + t)
                    .retrieve()
                    .body(Map.class));
        } catch (HttpClientErrorException.NotFound notFound) {
            return null;
        }
    }

    private <T> T withAuth(java.util.function.Function<String, T> call) {
        return call.apply(currentToken());
    }

    private String currentToken() {
        if (token == null) {
            token = login();
        }
        return token;
    }

    @SuppressWarnings("unchecked")
    private String login() {
        Map<String, Object> csrfBody = http.get().uri("/api/auth/csrf").retrieve().body(Map.class);
        csrf = csrfBody == null ? null : String.valueOf(csrfBody.get("csrfToken"));
        if (csrf == null || csrf.isBlank() || "null".equals(csrf)) {
            throw new IllegalStateException("La WebUI Open5GS n'a pas renvoyé de jeton CSRF");
        }

        var form = new LinkedMultiValueMap<String, String>();
        form.add("username", props.username());
        form.add("password", props.password());
        http.post()
                .uri("/api/auth/login")
                .header("x-csrf-token", csrf)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .exchange((request, response) -> {
                    try {
                        response.getBody().readAllBytes();
                    } catch (IOException e) {
                        throw new IllegalStateException("Lecture de la réponse de login impossible", e);
                    }
                    if (response.getStatusCode().is2xxSuccessful() || response.getStatusCode().is3xxRedirection()) {
                        return null;
                    }
                    throw new IllegalStateException(
                            "Identifiants refusés par la WebUI Open5GS (" + response.getStatusCode().value() + ")");
                });

        Map<String, Object> session = http.get().uri("/api/auth/session").retrieve().body(Map.class);
        Object authToken = session == null ? null : session.get("authToken");
        if (authToken == null || authToken.toString().isBlank()) {
            throw new IllegalStateException("La WebUI Open5GS n'a pas renvoyé de authToken");
        }
        log.info("Connecté à la WebUI Open5GS ({}) en tant que {}", props.baseUrl(), props.username());
        return authToken.toString();
    }

    private void remember(List<String> setCookies) {
        if (setCookies == null) {
            return;
        }
        for (String line : setCookies) {
            String pair = line.split(";", 2)[0];
            int eq = pair.indexOf('=');
            if (eq > 0) {
                cookies.put(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
            }
        }
    }

    private String cookieHeader() {
        return cookies.entrySet().stream()
                .map(e -> e.getKey() + "=" + e.getValue())
                .reduce((a, b) -> a + "; " + b)
                .orElse("");
    }
}
