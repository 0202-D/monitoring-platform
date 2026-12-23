package com.monitoring.apigateway;

import com.monitoring.apigateway.security.TestSecurityConfig;
import com.monitoring.apigateway.testutil.CoreApiMock;
import com.monitoring.apigateway.testutil.TestJwtUtil;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Функциональные тесты API Gateway: маршрутизация, безопасность, CORS,
 * корреляционный ID. Core API имитируется встроенным JDK HttpServer на порту 18099.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
        "KEYCLOAK_ISSUER_URI=test-issuer",
        "gateway.security.jwt-decoder.enabled=false",
        "RATE_LIMIT_ENABLED=false",
        "CORE_API_URL=http://127.0.0.1:18099"
    }
)
@Import(TestSecurityConfig.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GatewayFunctionalTest {

    private static final int CORE_API_PORT = 18099;

    @LocalServerPort
    private int port;

    private WebTestClient webTestClient;

    private static CoreApiMock coreApi;
    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private Environment environment;

    @BeforeAll
    static void startMock() throws Exception {
        coreApi = new CoreApiMock();
        coreApi.start(CORE_API_PORT);
    }

    @BeforeEach
    void setUp() {
        webTestClient = WebTestClient
                .bindToServer()
                .baseUrl("http://localhost:" + port)
                .build();

        coreApi.requests().clear();
    }

    @AfterAll
    static void tearDown() {
        if (coreApi != null) {
            coreApi.stop();
        }
    }

    // ---------- маршрутизация ----------

    @Test
    void forwardsRequestToCoreApiPreservingPathQueryMethodHeadersAndBody() {
        String token = TestJwtUtil.validUserToken();
        webTestClient.post()
            .uri("/api/monitors?type=HTTP&active=true")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
            .header("X-Correlation-ID", "my-corr-1")
            .header("X-Custom-Header", "x")
            .header("X-Authenticated-User", "spoofed-user")
            .header("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue("{\"targetUrl\":\"https://example.com\"}")
            .exchange()
            .expectStatus().isOk()
            .expectHeader().valueEquals("X-Correlation-ID", "my-corr-1");

        assertThat(coreApi.requests()).hasSize(1);
        CoreApiMock.MockRequest req = coreApi.requests().get(0);
        assertThat(req.method).isEqualTo("POST");
        assertThat(req.path).isEqualTo("/api/monitors");
        assertThat(req.query).isEqualTo("type=HTTP&active=true");
        assertThat(req.headers.get(HttpHeaders.AUTHORIZATION))
            .containsExactly("Bearer " + token);
        assertThat(req.headers.get("X-Correlation-ID")).containsExactly("my-corr-1");
        assertThat(req.headers.get("X-Custom-Header")).containsExactly("x");
        assertThat(req.headers.get("X-Authenticated-User")).isNull();
        assertThat(req.headers.get("traceparent")).isNotNull();
        assertThat(req.headers.get("traceparent").get(0))
            .startsWith("00-4bf92f3577b34da6a3ce929d0e0e4736-");
        assertThat(req.body).isEqualTo("{\"targetUrl\":\"https://example.com\"}");
    }

    @Test
    void preservesResponseStatusAndBody() {
        webTestClient.get()
            .uri("/api/monitors")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestJwtUtil.validUserToken())
            .exchange()
            .expectStatus().isOk()
            .expectBody().json("{\"status\":\"ok\"}");
    }

    // ---------- безопасность ----------

    @Test
    void requestWithoutTokenReturns401AndCorrelationId() {
        webTestClient.get().uri("/api/monitors")
            .header("X-Correlation-ID", "unauthenticated-request")
            .exchange()
            .expectStatus().isUnauthorized()
            .expectHeader().valueEquals("X-Correlation-ID", "unauthenticated-request");
    }

    @Test
    void requestWithInvalidJwtReturns401() {
        webTestClient.get().uri("/api/monitors")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestJwtUtil.invalidToken())
            .exchange()
            .expectStatus().isUnauthorized();
    }

    @Test
    void requestWithInvalidSignatureReturns401() {
        webTestClient.get().uri("/api/monitors")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestJwtUtil.invalidSignatureToken())
            .exchange()
            .expectStatus().isUnauthorized();
    }

    @Test
    void requestWithExpiredJwtReturns401() {
        webTestClient.get().uri("/api/monitors")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestJwtUtil.expiredToken())
            .exchange()
            .expectStatus().isUnauthorized();
    }

    @Test
    void requestWithWrongIssuerReturns401() {
        webTestClient.get().uri("/api/monitors")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestJwtUtil.wrongIssuerToken())
            .exchange()
            .expectStatus().isUnauthorized();
    }

    @Test
    void requestWithValidJwtIsForwardedToCoreApi() {
        String token = TestJwtUtil.validUserToken();
        webTestClient.get().uri("/api/monitors")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
            .exchange()
            .expectStatus().isOk();

        assertThat(coreApi.requests()).hasSize(1);
        assertThat(coreApi.requests().get(0).headers.get(HttpHeaders.AUTHORIZATION))
            .containsExactly("Bearer " + token);
    }

    // ---------- корреляционный ID ----------

    @Test
    void correlationIdIsGeneratedWhenAbsentAndReturnedInResponse() {
        webTestClient.get().uri("/api/monitors")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestJwtUtil.validUserToken())
            .exchange()
            .expectStatus().isOk()
            .expectHeader().exists("X-Correlation-ID");

        assertThat(coreApi.requests()).hasSize(1);
        String forwarded = coreApi.requests().get(0).headers.get("X-Correlation-ID").get(0);
        assertThat(forwarded).isNotNull();
        assertThat(forwarded).matches("^[a-zA-Z0-9._-]+$");
    }

    @Test
    void correlationIdIsPreservedWhenValidAndForwarded() {
        String cid = "valid_corr.ID-123";
        webTestClient.get().uri("/api/monitors")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestJwtUtil.validUserToken())
            .header("X-Correlation-ID", cid)
            .exchange()
            .expectStatus().isOk()
            .expectHeader().valueEquals("X-Correlation-ID", cid);

        assertThat(coreApi.requests()).hasSize(1);
        assertThat(coreApi.requests().get(0).headers.get("X-Correlation-ID")).containsExactly(cid);
    }

    @Test
    void invalidCorrelationIdIsReplaced() {
        webTestClient.get().uri("/api/monitors")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestJwtUtil.validUserToken())
            .header("X-Correlation-ID", "bad id!@#")
            .exchange()
            .expectStatus().isOk()
            .expectHeader().exists("X-Correlation-ID")
            .expectHeader().value("X-Correlation-ID", value -> {
                assertThat(value).isNotEqualTo("bad id!@#");
                assertThat(value).matches("^[a-zA-Z0-9._-]+$");
            });
    }

    // ---------- Actuator / observability ----------

    @Test
    void healthEndpointIsPublic() {
        webTestClient.get().uri("/actuator/health")
            .exchange()
            .expectStatus().isOk()
            .expectBody().jsonPath("$.status").isEqualTo("UP");
    }

    @Test
    void prometheusEndpointIsPublicAndExposed() {
        webTestClient.get().uri("/actuator/prometheus")
            .exchange()
            .expectStatus().isOk()
            .expectBody(String.class)
            .value(body -> assertThat(body).contains("jvm_memory_used_bytes"));
    }

    // ---------- CORS ----------

    @Test
    void preflightForAllowedOriginReturnsCorsHeaders() {
        webTestClient.options().uri("/api/monitors")
                .header("Origin", "http://localhost:8083")
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "Authorization, Content-Type")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals(
                        "Access-Control-Allow-Origin", "http://localhost:8083")
                .expectHeader().value("Access-Control-Allow-Methods", value ->
                        assertThat(value).contains("GET", "POST", "OPTIONS"))
                .expectHeader().valueEquals(
                        "Access-Control-Allow-Credentials", "true");
    }

    @Test
    void preflightForDisallowedOriginDoesNotExposeCorsHeaders() {
        webTestClient.options().uri("/api/monitors")
            .header("Origin", "http://evil.example.com")
            .header("Access-Control-Request-Method", "POST")
            .exchange()
            .expectHeader().doesNotExist("Access-Control-Allow-Origin");
    }
}
