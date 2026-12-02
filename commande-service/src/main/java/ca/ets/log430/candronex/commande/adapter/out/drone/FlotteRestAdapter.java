package ca.ets.log430.candronex.commande.adapter.out.drone;

import ca.ets.log430.candronex.commande.domain.ConsultationFlottePort;
import ca.ets.log430.candronex.commun.adapter.in.web.CorrelationIdFilter;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Component
class FlotteRestAdapter implements ConsultationFlottePort {
    private final RestClient client;

    FlotteRestAdapter(RestClient.Builder builder,
                      @Value("${FLEET_MANAGEMENT_URL:http://fleet-management-service:8084}") String url) {
        var delais = new SimpleClientHttpRequestFactory();
        delais.setConnectTimeout(Duration.ofSeconds(2));
        delais.setReadTimeout(Duration.ofSeconds(3));
        client = builder.baseUrl(url).requestFactory(delais).build();
    }

    @Override
    public Optional<List<String>> trouverDrones(UUID flotteId) {
        var auth = (JwtAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();
        try {
            FlotteDto flotte = client.get()
                    .uri("/api/drone-service/v1/flotte/{flotteId}", flotteId)
                    .headers(headers -> headers.setBearerAuth(auth.getToken().getTokenValue()))
                    .header(CorrelationIdFilter.EN_TETE, MDC.get(CorrelationIdFilter.CLE_MDC))
                    .retrieve()
                    .body(FlotteDto.class);
            if (flotte == null || flotte.drones() == null) {
                throw new DroneServiceIndisponibleException();
            }
            return Optional.of(flotte.drones());
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        } catch (RestClientException e) {
            throw new DroneServiceIndisponibleException();
        }
    }

    record FlotteDto(List<String> drones) {}
}
