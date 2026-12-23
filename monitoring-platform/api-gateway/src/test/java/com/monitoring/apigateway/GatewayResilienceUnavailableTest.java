package com.monitoring.apigateway;

import com.monitoring.apigateway.security.TestSecurityConfig;
import com.monitoring.apigateway.testutil.TestJwtUtil;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.web.reactive.server.WebTestClient;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Тесты устойчивости: Core API недоступен (503) и превышение времени ожидания (504).
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
        "KEYCLOAK_ISSUER_URI=test-issuer",
        "gateway.security.jwt-decoder.enabled=false",
        "RATE_LIMIT_ENABLED=false",
        "CORE_API_URL=http://127.0.0.1:1", // закрытый порт: соединение отклоняется
        "GATEWAY_CONNECTION_TIMEOUT=2000"
    }
)
@Import(TestSecurityConfig.class)
class GatewayResilienceUnavailableTest {

    @LocalServerPort
    private int port;

    private WebTestClient webTestClient;

    @org.junit.jupiter.api.BeforeEach
    void setUp() {
        webTestClient = WebTestClient
            .bindToServer()
            .baseUrl("http://localhost:" + port)
            .responseTimeout(java.time.Duration.ofSeconds(15))
            .build();
    }

    @Test
    void coreApiUnavailableReturns503WithoutStackTrace() {
        webTestClient.get().uri("/api/monitors")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestJwtUtil.validUserToken())
            .exchange()
            .expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE)
            .expectBody().jsonPath("$.error").isEqualTo("service_unavailable")
            .jsonPath("$.correlationId").exists()
            .consumeWith(result -> assertThat(new String(result.getResponseBody(), java.nio.charset.StandardCharsets.UTF_8))
                .doesNotContain("127.0.0.1", "stackTrace", "Connection refused"));
    }
}
