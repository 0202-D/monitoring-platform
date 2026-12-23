package com.monitoring.apigateway;

import com.monitoring.apigateway.security.TestSecurityConfig;
import com.monitoring.apigateway.testutil.CoreApiMock;
import com.monitoring.apigateway.testutil.TestJwtUtil;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * Тест превышения времени ожидания ответа от Core API (504).
 * Core API имитируется сервером на порту 18098, который никогда не отвечает.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
        "KEYCLOAK_ISSUER_URI=test-issuer",
        "gateway.security.jwt-decoder.enabled=false",
        "RATE_LIMIT_ENABLED=false",
        "CORE_API_URL=http://127.0.0.1:18098",
        "GATEWAY_RESPONSE_TIMEOUT=1500"
    }
)
@Import(TestSecurityConfig.class)
@AutoConfigureWebTestClient
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GatewayResilienceTimeoutTest {

    private static final int CORE_API_PORT = 18098;

    @Autowired
    private WebTestClient webTestClient;

    private static CoreApiMock coreApi;

    @BeforeAll
    static void startMock() throws Exception {
        coreApi = new CoreApiMock().hang(true);
        coreApi.start(CORE_API_PORT);
    }

    @AfterAll
    static void tearDown() {
        if (coreApi != null) {
            coreApi.stop();
        }
    }

    @Test
    void coreApiTimeoutReturns504() {
        webTestClient.get().uri("/api/monitors")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestJwtUtil.validUserToken())
            .exchange()
            .expectStatus().isEqualTo(HttpStatus.GATEWAY_TIMEOUT); // 504
    }
}
