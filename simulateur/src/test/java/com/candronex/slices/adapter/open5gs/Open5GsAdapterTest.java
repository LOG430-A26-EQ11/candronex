package com.candronex.slices.adapter.open5gs;

import com.candronex.slices.domain.DroneSubscriber;
import com.candronex.slices.domain.SliceDefinition;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.http.HttpStatus.FOUND;
import static org.springframework.http.HttpStatus.NOT_FOUND;

/** Dialogue avec une WebUI Open5GS simulée. */
class Open5GsAdapterTest {

    private static final SliceDefinition C2 =
            new SliceDefinition("telco", 2, "010101", "telco0101", 80, 1, "10 Mbps", "10 Mbps");
    private static final DroneSubscriber DRONE = new DroneSubscriber(
            "208930000000101", "0900000101",
            "8baf473f2f8fd09487cccbd7097c6862", "8e27b6af0e692e750f32667a3b14605d",
            List.of(C2));

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final Open5GsAdapter adapter = new Open5GsAdapter(
            new Open5GsWebUiClient(builder, new Open5GsProperties("http://open5gs:9999", "admin", "1423", "20893")));

    @Test
    void creeLAbonneQuandIlNExistePas() {
        expectLogin();
        server.expect(requestTo("http://open5gs:9999/api/db/Subscriber/208930000000101"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer jwt-1"))
                .andRespond(withStatus(NOT_FOUND));
        server.expect(requestTo("http://open5gs:9999/api/auth/csrf"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"csrfToken\":\"csrf-2\"}", APPLICATION_JSON));
        server.expect(requestTo("http://open5gs:9999/api/db/Subscriber"))
                .andExpect(header("x-csrf-token", "csrf-2"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.imsi").value("208930000000101"))
                .andExpect(jsonPath("$.slice[0].sst").value(2))
                .andExpect(jsonPath("$.slice[0].session[0].name").value("telco0101"))
                .andRespond(withSuccess("{\"_id\":\"abc\"}", APPLICATION_JSON));

        adapter.provision(DRONE, List.of(C2));

        server.verify();
    }

    @Test
    void relitLesClesDeSlice() {
        expectLogin();
        server.expect(requestTo("http://open5gs:9999/api/db/Subscriber/208930000000101"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {"_id":"abc","imsi":"208930000000101","slice":[
                          {"sst":1,"sd":"000002"},
                          {"sst":2,"sd":"000001"}]}
                        """, APPLICATION_JSON));

        assertThat(adapter.subscribedSlices(DRONE)).containsExactly("01000002", "02000001");

        server.verify();
    }

    private void expectLogin() {
        server.expect(requestTo("http://open5gs:9999/api/auth/csrf"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"csrfToken\":\"csrf-1\"}", APPLICATION_JSON)
                        .header("Set-Cookie", "connect.sid=session; Path=/"));
        server.expect(requestTo("http://open5gs:9999/api/auth/login"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("x-csrf-token", "csrf-1"))
                .andRespond(withStatus(FOUND).header("Location", "/"));
        server.expect(requestTo("http://open5gs:9999/api/auth/session"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"authToken\":\"jwt-1\"}", APPLICATION_JSON));
    }
}
