package com.monitoring.webui.client;

import com.monitoring.webui.client.CoreApiClient.CoreApiException;
import com.monitoring.webui.client.dto.CreateMonitorRequestDto;
import com.monitoring.webui.client.dto.MonitorDto;
import com.monitoring.webui.client.dto.UpdateMonitorRequestDto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** Что пользователь увидит, когда core-api объясняет ошибку в едином формате ApiError. */
class CoreApiClientErrorMessagesTest {

    private static final String BASE_URL = "http://core-api.test";
    private static final UUID MONITOR_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final CreateMonitorRequestDto CREATE = new CreateMonitorRequestDto("DNS", "example.com SRV", 300);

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

    @Test
    void createMonitorShowsTheServersExplanationOfAValidationError() {
        server.expect(requestTo(BASE_URL + "/api/monitors"))
            .andRespond(apiError(HttpStatus.BAD_REQUEST, "Тип DNS-записи должен быть одним из: A, AAAA, CNAME, MX, NS, TXT"));

        assertThatThrownBy(() -> client.createMonitor(CREATE))
            .isInstanceOf(CoreApiException.class)
            .hasMessage("Тип DNS-записи должен быть одним из: A, AAAA, CNAME, MX, NS, TXT");
    }

    @Test
    void freePlanLimitKeepsItsOwnWordingEvenWhenTheServerSendsAMessage() {
        server.expect(requestTo(BASE_URL + "/api/monitors"))
            .andRespond(apiError(HttpStatus.PAYMENT_REQUIRED, "Лимит мониторов"));

        assertThatThrownBy(() -> client.createMonitor(CREATE))
            .isInstanceOf(CoreApiException.class)
            .hasMessageContaining("лимит FREE-плана");
    }

    @Test
    void updateMonitorShowsTheServersExplanation() {
        server.expect(requestTo(BASE_URL + "/api/monitors/" + MONITOR_ID))
            .andRespond(apiError(HttpStatus.BAD_REQUEST, "Для записи A ожидается IPv4-адрес, например 93.184.216.34"));

        assertThatThrownBy(() -> client.updateMonitor(MONITOR_ID, new UpdateMonitorRequestDto("example.com A x", 300, true)))
            .hasMessage("Для записи A ожидается IPv4-адрес, например 93.184.216.34");
    }

    @Test
    void notFoundOnUpdateStillSaysThatTheMonitorIsGone() {
        server.expect(requestTo(BASE_URL + "/api/monitors/" + MONITOR_ID))
            .andRespond(apiError(HttpStatus.NOT_FOUND, "Монитор не найден"));

        assertThatThrownBy(() -> client.updateMonitor(MONITOR_ID, new UpdateMonitorRequestDto("https://example.com", 300, true)))
            .hasMessage("Монитор не найден или уже удалён");
    }

    @Test
    void deleteConflictShowsTheServersExplanation() {
        server.expect(requestTo(BASE_URL + "/api/monitors/" + MONITOR_ID))
            .andRespond(apiError(HttpStatus.CONFLICT, "Конфликт данных"));

        assertThatThrownBy(() -> client.deleteMonitor(MONITOR_ID)).hasMessage("Конфликт данных");
    }

    @Test
    void deleteOfAnAlreadyDeletedMonitorIsStillSilent() {
        server.expect(requestTo(BASE_URL + "/api/monitors/" + MONITOR_ID))
            .andRespond(apiError(HttpStatus.NOT_FOUND, "Монитор не найден"));

        assertThatCode(() -> client.deleteMonitor(MONITOR_ID)).doesNotThrowAnyException();
    }

    // ---------- чего пользователь видеть не должен ----------

    @Test
    void serverErrorsShowAGenericTextWithStatusNotTheBody() {
        server.expect(requestTo(BASE_URL + "/api/monitors"))
            .andRespond(apiError(HttpStatus.INTERNAL_SERVER_ERROR, "Внутренняя ошибка сервера"));

        assertThatThrownBy(() -> client.listMonitors())
            .hasMessage("Не удалось загрузить список мониторов: 500 INTERNAL_SERVER_ERROR");
    }

    @Test
    void errorPageFromAProxyIsNotShown() {
        server.expect(requestTo(BASE_URL + "/api/monitors"))
            .andRespond(withStatus(HttpStatus.BAD_GATEWAY).contentType(MediaType.TEXT_HTML)
                .body("<html><body>502 Bad Gateway nginx/1.25</body></html>"));

        assertThatThrownBy(() -> client.createMonitor(CREATE))
            .hasMessage("Не удалось создать монитор: 502 BAD_GATEWAY");
    }

    @Test
    void networkFailureDoesNotLeakTheServiceAddressOrSocketDetails() {
        server.expect(requestTo(BASE_URL + "/api/monitors")).andRespond(networkFailure());

        assertThatThrownBy(() -> client.listMonitors())
            .hasMessage("Не удалось загрузить список мониторов: core-api недоступен");
    }

    @Test
    void networkFailureOnCreateDoesNotLeakDetailsEither() {
        server.expect(requestTo(BASE_URL + "/api/monitors")).andRespond(networkFailure());

        assertThatThrownBy(() -> client.createMonitor(CREATE)).hasMessage("core-api недоступен");
    }

    @Test
    void emptyListBodyBecomesAnEmptyList() {
        server.expect(requestTo(BASE_URL + "/api/monitors")).andRespond(withSuccess());

        List<MonitorDto> monitors = client.listMonitors();

        assertThat(monitors).isEmpty();
    }

    private static ResponseCreator apiError(HttpStatus status, String message) {
        return withStatus(status).contentType(MediaType.APPLICATION_JSON).body(ApiErrorsTest.apiError(status.value(), message));
    }

    private static ResponseCreator networkFailure() {
        return request -> {
            throw new IOException("Connection refused: localhost/127.0.0.1:8082");
        };
    }
}
