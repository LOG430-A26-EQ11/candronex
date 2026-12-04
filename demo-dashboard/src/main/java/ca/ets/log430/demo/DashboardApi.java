package ca.ets.log430.demo;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

@RestController
class DashboardApi {
    private static final String DRONE = "/api/drone-service/v1/drone";
    private static final String FLEET = "/api/drone-service/v1/flotte";
    private static final String ORDER = "/api/commande-service/v1/commande";
    private static final String UUID = "/[0-9a-fA-F-]{36}";
    private static final String DRONE_ID = "/[A-Za-z0-9-]{1,64}";
    private static final Map<String, Pattern> ROUTES = Map.of(
            "GET", Pattern.compile(DRONE + DRONE_ID + "|" + FLEET + UUID
                    + "(?:/ordres" + UUID + "/suivi)?|" + ORDER + UUID
                    + "|/api/slice-service/v1/service" + UUID),
            "POST", Pattern.compile(DRONE + "|" + FLEET + "|" + ORDER + "/flotte|"
                    + ORDER + UUID + "/(?:reprise|annulation)"),
            "PUT", Pattern.compile(FLEET + UUID + "/drones" + DRONE_ID),
            "DELETE", Pattern.compile(FLEET + UUID + "/drones" + DRONE_ID));
    private static final Pattern QUERY = Pattern.compile(
            "(?:page=[0-9]{1,8}|taille=[0-9]{1,3}|pret=(?:true|false)|configuration=[A-Z_]+)"
            + "(?:&(?:page=[0-9]{1,8}|taille=[0-9]{1,3}|pret=(?:true|false)|configuration=[A-Z_]+))*");
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    private final ObjectMapper json;
    private final KafkaObserver observer;
    private final String gateway;
    private final String keycloak;
    private final JwtDecoder decoder;

    DashboardApi(ObjectMapper json, KafkaObserver observer,
                 @Value("${dashboard.gateway}") String gateway,
                 @Value("${dashboard.keycloak}") String keycloak,
                 @Value("${dashboard.issuer}") String issuer) {
        this.json = json;
        this.observer = observer;
        this.gateway = gateway;
        this.keycloak = keycloak;
        var jwtDecoder = NimbusJwtDecoder.withJwkSetUri(keycloak + "/protocol/openid-connect/certs").build();
        jwtDecoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(issuer));
        this.decoder = jwtDecoder;
    }

    record Credentials(String clientId, String secret) {}
    record Login(String tenant, String token, Instant expires) {
        boolean valid() { return expires.isAfter(Instant.now()); }
    }

    @PostMapping("/demo/session")
    Map<String, Object> login(@RequestBody Credentials credentials, HttpServletRequest request)
            throws IOException, InterruptedException {
        checkMutation(request);
        if (credentials.clientId() == null || credentials.clientId().length() > 200
                || credentials.secret() == null || credentials.secret().length() > 2048) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String form = "grant_type=client_credentials&client_id=" + encode(credentials.clientId())
                + "&client_secret=" + encode(credentials.secret());
        var response = send(HttpRequest.newBuilder(URI.create(keycloak + "/protocol/openid-connect/token"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)));
        if (response.statusCode() != 200) {
            throw new ResponseStatusException(response.statusCode() >= 500
                    ? HttpStatus.BAD_GATEWAY : HttpStatus.UNAUTHORIZED, "Connexion Keycloak refusée");
        }
        String token = json.readTree(response.body()).path("access_token").asText();
        Jwt jwt;
        try {
            jwt = decoder.decode(token);
        } catch (JwtException ex) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Jeton Keycloak invalide");
        }
        String tenant = jwt.getClaimAsString("azp");
        if (!Objects.equals(tenant, credentials.clientId()) || jwt.getAudience() == null
                || !jwt.getAudience().contains("candronex-api") || jwt.getExpiresAt() == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Jeton B2B requis");
        }
        HttpSession previous = request.getSession(false);
        if (previous != null) previous.invalidate();
        var login = new Login(tenant, token, jwt.getExpiresAt());
        request.getSession().setAttribute("login", login);
        return identity(login);
    }

    @GetMapping("/demo/session")
    Map<String, Object> session(HttpServletRequest request) {
        return identity(requireLogin(request.getSession(false)));
    }

    @DeleteMapping("/demo/session")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(HttpServletRequest request) {
        checkMutation(request);
        HttpSession session = request.getSession(false);
        if (session != null) session.invalidate();
    }

    @RequestMapping("/api/**")
    ResponseEntity<byte[]> proxy(HttpServletRequest request, @RequestBody(required = false) byte[] body)
            throws IOException, InterruptedException {
        Login login = requireLogin(request.getSession(false));
        String method = request.getMethod();
        String path = request.getRequestURI();
        String query = request.getQueryString();
        Pattern allowed = ROUTES.get(method);
        if (allowed == null || !allowed.matcher(path).matches()
                || (query != null && (!path.endsWith("/suivi") || !QUERY.matcher(query).matches()))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (!"GET".equals(method)) checkMutation(request);
        var upstream = HttpRequest.newBuilder(URI.create(gateway + path + (query == null ? "" : "?" + query)))
                .header("Authorization", "Bearer " + login.token())
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofByteArray(body));
        if (body != null) upstream.header("Content-Type", "application/json");
        for (String name : new String[]{"Idempotency-Key", "X-Correlation-Id", "traceparent"}) {
            String value = request.getHeader(name);
            if (value != null) upstream.header(name, value);
        }
        var response = send(upstream);
        var result = ResponseEntity.status(response.statusCode()).cacheControl(CacheControl.noStore());
        response.headers().firstValue("Location").ifPresent(value -> result.header("Location", value));
        response.headers().firstValue("Content-Type").filter(value -> value.startsWith("application/json")
                || value.startsWith("application/problem+json")).ifPresent(value -> result.header("Content-Type", value));
        if (response.headers().firstValue("Content-Type").isEmpty()
                || !response.headers().firstValue("Content-Type").orElse("").contains("json")) {
            result.contentType(MediaType.TEXT_PLAIN);
        }
        return result.header("X-Content-Type-Options", "nosniff").body(response.body());
    }

    @GetMapping(value = "/demo/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    ResponseEntity<StreamingResponseBody> events(HttpServletRequest request,
            @RequestHeader(value = "Last-Event-ID", required = false) Long last) {
        HttpSession session = request.getSession(false);
        Login login = requireLogin(session);
        return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM).cacheControl(CacheControl.noStore())
                .header("X-Accel-Buffering", "no")
                .body(out -> observer.stream(login.tenant(), last, out, () -> isCurrent(session, login)));
    }

    private HttpResponse<byte[]> send(HttpRequest.Builder request) throws InterruptedException {
        try {
            return http.send(request.timeout(Duration.ofSeconds(20)).build(), HttpResponse.BodyHandlers.ofByteArray());
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Service amont indisponible");
        }
    }

    private static void checkMutation(HttpServletRequest request) {
        if (!"1".equals(request.getHeader("X-Dashboard-Request"))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }

    private static Login requireLogin(HttpSession session) {
        if (session != null && session.getAttribute("login") instanceof Login login && login.valid()) return login;
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }

    private static boolean isCurrent(HttpSession session, Login login) {
        try {
            return login.valid() && session.getAttribute("login") == login;
        } catch (IllegalStateException expired) {
            return false;
        }
    }

    private static Map<String, Object> identity(Login login) {
        return Map.of("clientId", login.tenant(), "expiresAt", login.expires());
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
