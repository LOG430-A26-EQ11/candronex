package ca.ets.log430.candronex.flotte.adapter.out.commande;

import ca.ets.log430.candronex.commun.adapter.in.web.CorrelationIdFilter;
import ca.ets.log430.candronex.flotte.adapter.out.persistence.SuiviFlotteJdbcRepository.LigneSuivi;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Component
public class SuiviOrdreRestAdapter {
    private final RestClient client;

    SuiviOrdreRestAdapter(RestClient.Builder builder,
                         @Value("${COMMANDE_SERVICE_URL:http://commande-service:8082}") String url) {
        var delais = new SimpleClientHttpRequestFactory();
        delais.setConnectTimeout(Duration.ofSeconds(2));
        delais.setReadTimeout(Duration.ofSeconds(3));
        client = builder.baseUrl(url).requestFactory(delais).build();
    }

    public List<LigneSuivi> lire(UUID flotteId, UUID ordreId, String jeton) {
        try {
            OrdreDto ordre = client.get()
                    .uri("/internal/flottes/{flotteId}/ordres/{ordreId}", flotteId, ordreId)
                    .headers(headers -> headers.setBearerAuth(jeton))
                    .header(CorrelationIdFilter.EN_TETE, MDC.get(CorrelationIdFilter.CLE_MDC))
                    .retrieve()
                    .body(OrdreDto.class);
            if (ordre == null || ordre.elements() == null || ordre.elements().isEmpty()) {
                throw indisponible(null);
            }

            // La version zéro désigne une lecture REST de référence, hors projection événementielle.
            Instant luLe = Instant.now();
            return ordre.elements().stream()
                    .map(element -> new LigneSuivi(ordre.etat(), 0, ordre.elements().size(), luLe, element.droneId(), element.typeService(),
                            element.etat().configuration, "UNKNOWN",
                            element.etat() == EtatElement.ECHEC ? "PROVISIONNEMENT_ECHOUE" : null))
                    .toList();
        } catch (HttpClientErrorException.NotFound e) {
            return List.of();
        } catch (RestClientException e) {
            throw indisponible(e);
        }
    }

    private static ResponseStatusException indisponible(Throwable cause) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "Le suivi REST de l’ordre est momentanément indisponible.", cause);
    }

    record OrdreDto(String etat, List<ElementDto> elements) {}
    record ElementDto(String droneId, String typeService, EtatElement etat) {}

    enum EtatElement {
        RECU("PENDING"), EN_COURS("CONFIGURING"), ACTIF("CONFIGURED"), ECHEC("FAILED"),
        ANNULE("CANCELLED"), COMPENSE("COMPENSATED");

        private final String configuration;

        EtatElement(String configuration) {
            this.configuration = configuration;
        }
    }
}
