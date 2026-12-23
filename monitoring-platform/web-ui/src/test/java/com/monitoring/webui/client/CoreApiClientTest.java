package com.monitoring.webui.client;

import com.monitoring.webui.client.CoreApiClient.CoreApiException;
import com.monitoring.webui.client.dto.CreateMonitorRequestDto;
import com.monitoring.webui.client.dto.MonitorDto;
import com.monitoring.webui.client.dto.UpdateMonitorRequestDto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Клиент core-api проверяется без сети и без Spring-контекста: RestClient.Builder
 * подключается к подставному серверу, который сверяет адрес, метод, заголовки и тело
 * запроса и отдаёт заготовленные ответы.
 *
 * Тесты предполагают, что клиенты и AccessTokenProvider лежат в пакете com.monitoring.webui.client,
 * а DTO в com.monitoring.webui.client.dto. Если у вас иначе, поправьте package и import:
 * компилятор подскажет.
 */
class CoreApiClientTest {

    private static final String BASE_URL = "http://core-api.test";
    private static final UUID MONITOR_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");

    private static final String TWO_MONITORS = """
        [
          {"id":"11111111-2222-3333-4444-555555555555","type":"HTTP","targetUrl":"https://example.com",
           "checkIntervalSeconds":300,"currentStatus":"UP","active":true,"nextCheckAt":"2026-01-01T10:00:00Z"},
          {"id":"66666666-7777-8888-9999-000000000000","type":"DNS","targetUrl":"example.com MX",
           "checkIntervalSeconds":60,"currentStatus":"UNKNOWN","active":false,"nextCheckAt":null}
        ]
        """;

    private MockRestServiceServer server;
    private CoreApiClient client;

    @BeforeEach
    void setUp() {
        AccessTokenProvider tokenProvider = mock(AccessTokenProvider.class);
        when(tokenProvider.currentAccessToken()).thenReturn("test-token");

        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new CoreApiClient(BASE_URL, builder, tokenProvider, null, null);
    }

    // ---------- список мониторов ----------

    @Test
    void listMonitorsSendsBearerTokenAndMapsResponse() {
        server.expect(requestTo(BASE_URL + "/api/monitors"))
            .andExpect(method(HttpMethod.GET))
            .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer test-token"))
            .andRespond(withSuccess(TWO_MONITORS, MediaType.APPLICATION_JSON));

        List<MonitorDto> monitors = client.listMonitors();

        assertThat(monitors).hasSize(2);
        assertThat(monitors.get(0).id()).isEqualTo(MONITOR_ID);
        assertThat(monitors.get(0).type()).isEqualTo("HTTP");
        assertThat(monitors.get(0).targetUrl()).isEqualTo("https://example.com");
        assertThat(monitors.get(0).currentStatus()).isEqualTo("UP");
        assertThat(monitors.get(0).nextCheckAt()).isNotNull();
        // монитор, который ещё ни разу не проверялся: даты следующей проверки может не быть
        assertThat(monitors.get(1).nextCheckAt()).isNull();
        server.verify();
    }

    @Test
    void listMonitorsWrapsServerErrorInCoreApiException() {
        server.expect(requestTo(BASE_URL + "/api/monitors"))
            .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThatThrownBy(() -> client.listMonitors())
            .isInstanceOf(CoreApiException.class)
            .hasMessageContaining("Не удалось загрузить список мониторов");
    }

    @Test
    void listMonitorsWrapsNetworkFailureInCoreApiException() {
        // Необработанное исключение здесь роняло бы Vaadin-сессию ("Connection lost" в браузере)
        server.expect(requestTo(BASE_URL + "/api/monitors")).andRespond(networkFailure());

        assertThatThrownBy(() -> client.listMonitors())
            .isInstanceOf(CoreApiException.class)
            .hasMessageContaining("Не удалось загрузить список мониторов");
    }

    // ---------- создание ----------

    @Test
    void createMonitorSendsRequestBodyAndReturnsCreatedMonitor() {
        server.expect(requestTo(BASE_URL + "/api/monitors"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer test-token"))
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(content().json("{\"type\":\"HTTP\",\"targetUrl\":\"https://example.com\"}"))
            .andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON)
                .body("{\"id\":\"11111111-2222-3333-4444-555555555555\",\"type\":\"HTTP\","
                    + "\"targetUrl\":\"https://example.com\",\"currentStatus\":\"UNKNOWN\"}"));

        MonitorDto created = client.createMonitor(new CreateMonitorRequestDto("HTTP", "https://example.com", 300));

        assertThat(created.id()).isEqualTo(MONITOR_ID);
        assertThat(created.currentStatus()).isEqualTo("UNKNOWN");
        server.verify();
    }

    @Test
    void createMonitorExplainsFreePlanLimitOnPaymentRequired() {
        // 402 core-api возвращает при достижении лимита бесплатного плана
        server.expect(requestTo(BASE_URL + "/api/monitors"))
            .andRespond(withStatus(HttpStatus.PAYMENT_REQUIRED));

        assertThatThrownBy(() -> client.createMonitor(new CreateMonitorRequestDto("HTTP", "https://example.com", 300)))
            .isInstanceOf(CoreApiException.class)
            .hasMessageContaining("лимит FREE-плана");
    }

    @Test
    void createMonitorReportsOtherHttpErrorsWithStatus() {
        server.expect(requestTo(BASE_URL + "/api/monitors"))
            .andRespond(withStatus(HttpStatus.BAD_REQUEST));

        assertThatThrownBy(() -> client.createMonitor(new CreateMonitorRequestDto("HTTP", "bad", 300)))
            .isInstanceOf(CoreApiException.class)
            .hasMessageContaining("Не удалось создать монитор")
            .hasMessageContaining("400");
    }

    @Test
    void createMonitorReportsUnreachableCoreApi() {
        server.expect(requestTo(BASE_URL + "/api/monitors")).andRespond(networkFailure());

        assertThatThrownBy(() -> client.createMonitor(new CreateMonitorRequestDto("HTTP", "https://example.com", 300)))
            .isInstanceOf(CoreApiException.class)
            .hasMessageContaining("core-api недоступен");
    }

    // ---------- изменение ----------

    @Test
    void updateMonitorSendsPutToMonitorUrl() {
        server.expect(requestTo(BASE_URL + "/api/monitors/" + MONITOR_ID))
            .andExpect(method(HttpMethod.PUT))
            .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer test-token"))
            .andExpect(content().json("{\"targetUrl\":\"https://example.org\"}"))
            .andRespond(withSuccess("{\"id\":\"11111111-2222-3333-4444-555555555555\","
                + "\"targetUrl\":\"https://example.org\"}", MediaType.APPLICATION_JSON));

        MonitorDto updated = client.updateMonitor(MONITOR_ID,
            new UpdateMonitorRequestDto("https://example.org", 600, true));

        assertThat(updated.targetUrl()).isEqualTo("https://example.org");
        server.verify();
    }

    @Test
    void updateMonitorExplainsThatMonitorIsGoneOnNotFound() {
        server.expect(requestTo(BASE_URL + "/api/monitors/" + MONITOR_ID))
            .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThatThrownBy(() -> client.updateMonitor(MONITOR_ID,
            new UpdateMonitorRequestDto("https://example.org", 600, true)))
            .isInstanceOf(CoreApiException.class)
            .hasMessageContaining("не найден или уже удалён");
    }

    @Test
    void updateMonitorReportsOtherHttpErrorsWithStatus() {
        server.expect(requestTo(BASE_URL + "/api/monitors/" + MONITOR_ID))
            .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThatThrownBy(() -> client.updateMonitor(MONITOR_ID,
            new UpdateMonitorRequestDto("https://example.org", 600, true)))
            .isInstanceOf(CoreApiException.class)
            .hasMessageContaining("Не удалось обновить монитор")
            .hasMessageContaining("500");
    }

    // ---------- удаление ----------

    @Test
    void deleteMonitorSendsDeleteToMonitorUrl() {
        server.expect(requestTo(BASE_URL + "/api/monitors/" + MONITOR_ID))
            .andExpect(method(HttpMethod.DELETE))
            .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer test-token"))
            .andRespond(withStatus(HttpStatus.NO_CONTENT));

        client.deleteMonitor(MONITOR_ID);

        server.verify();
    }

    @Test
    void deleteMonitorTreatsAlreadyDeletedMonitorAsSuccess() {
        // Монитор удалили в другой вкладке: для пользователя результат тот же
        server.expect(requestTo(BASE_URL + "/api/monitors/" + MONITOR_ID))
            .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThatCode(() -> client.deleteMonitor(MONITOR_ID)).doesNotThrowAnyException();
    }

    @Test
    void deleteMonitorReportsOtherHttpErrors() {
        server.expect(requestTo(BASE_URL + "/api/monitors/" + MONITOR_ID))
            .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThatThrownBy(() -> client.deleteMonitor(MONITOR_ID))
            .isInstanceOf(CoreApiException.class)
            .hasMessageContaining("Не удалось удалить монитор");
    }

    @Test
    void deleteMonitorReportsUnreachableCoreApi() {
        server.expect(requestTo(BASE_URL + "/api/monitors/" + MONITOR_ID)).andRespond(networkFailure());

        assertThatThrownBy(() -> client.deleteMonitor(MONITOR_ID))
            .isInstanceOf(CoreApiException.class)
            .hasMessageContaining("core-api недоступен");
    }

    private static ResponseCreator networkFailure() {
        return request -> {
            throw new IOException("connection refused");
        };
    }
}
