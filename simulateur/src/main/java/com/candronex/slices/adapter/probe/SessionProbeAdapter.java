package com.candronex.slices.adapter.probe;

import com.fasterxml.jackson.core.type.TypeReference;
import com.candronex.slices.port.EventPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Adaptateur du port {@link EventPort} : la sonde de sessions (docker/events/session-probe), {@code GET /events}.
 * La sonde observe le SMF d'Open5GS ; c'est le réseau qui constate qu'un drone est actif.
 */
@Component
public class SessionProbeAdapter implements EventPort {

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final ObjectMapper json;
    private final String baseUrl;

    public SessionProbeAdapter(@Value("${probe.url:http://localhost:8095}") String baseUrl, ObjectMapper json) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.json = json;
    }

    public String baseUrl() {
        return baseUrl;
    }

    @Override
    public List<Map<String, Object>> recentEvents(String supi, int limit) {
        StringBuilder query = new StringBuilder("/events?limit=").append(limit);
        if (supi != null && !supi.isBlank()) {
            query.append("&supi=").append(URLEncoder.encode(supi, StandardCharsets.UTF_8));
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + query))
                .timeout(Duration.ofSeconds(5))
                .GET()
                .build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new UnavailableException("La sonde répond " + response.statusCode() + " : " + response.body());
            }
            return json.readValue(response.body(), new TypeReference<>() {
            });
        } catch (IOException e) {
            throw new UnavailableException("La sonde de sessions n'est pas joignable à " + baseUrl
                    + ". Elle fait partie du compose : docker compose up -d session-probe");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UnavailableException("Lecture des événements interrompue");
        }
    }
}
