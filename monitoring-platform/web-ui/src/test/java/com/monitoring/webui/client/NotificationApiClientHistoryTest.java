package com.monitoring.webui.client;

import com.monitoring.webui.client.NotificationApiClient.NotificationApiException;
import com.monitoring.webui.client.dto.DeliveryHistoryPageDto;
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
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class NotificationApiClientHistoryTest {

    private static final String BASE_URL = "http://notification.test";
    private static final String HISTORY_URL = BASE_URL + "/api/notification-deliveries";

    private static final String PAGE = """
        {
          "items": [
            {"id":"11111111-2222-3333-4444-555555555555","channelType":"TELEGRAM","eventType":"MONITOR_DOWN",
             "targetUrl":"https://example.com","details":"ConnectException","occurredAt":"2026-01-01T10:00:00Z",
             "createdAt":"2026-01-01T10:00:01Z","finishedAt":"2026-01-01T10:00:03Z","status":"SENT","attempts":1,
             "nextAttemptAt":"2026-01-01T10:00:01Z","reason":null},
            {"id":"66666666-7777-8888-9999-000000000000","channelType":"EMAIL","eventType":"SSL_EXPIRING",
             "targetUrl":"example.org","details":null,"occurredAt":"2026-01-01T09:00:00Z",
             "createdAt":"2026-01-01T09:00:01Z","finishedAt":null,"status":"PENDING","attempts":2,
             "nextAttemptAt":"2026-01-01T09:01:00Z","reason":"Временный сбой, будет повторная попытка"}
          ],
          "nextCursor": 42
        }
        """;

    private MockRestServiceServer server;
    private NotificationApiClient client;

    @BeforeEach
    void setUp() {
        AccessTokenProvider tokenProvider = mock(AccessTokenProvider.class);
        when(tokenProvider.currentAccessToken()).thenReturn("test-token");
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new NotificationApiClient(BASE_URL, builder, tokenProvider, null, null);
    }

    @Test
    void mapsThePageAndSendsTheUsersToken() {
        server.expect(requestTo(HISTORY_URL + "?limit=20"))
            .andExpect(method(HttpMethod.GET))
            .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer test-token"))
            .andRespond(withSuccess(PAGE, MediaType.APPLICATION_JSON));

        DeliveryHistoryPageDto page = client.listDeliveries(null, null, null, 20);

        assertThat(page.nextCursor()).isEqualTo(42L);
        assertThat(page.items()).hasSize(2);
        assertThat(page.items().get(0).id()).isEqualTo(UUID.fromString("11111111-2222-3333-4444-555555555555"));
        assertThat(page.items().get(0).status()).isEqualTo("SENT");
        assertThat(page.items().get(0).occurredAt()).isEqualTo(Instant.parse("2026-01-01T10:00:00Z"));
        assertThat(page.items().get(0).reason()).isNull();
        assertThat(page.items().get(1).finishedAt()).isNull();
        assertThat(page.items().get(1).reason()).isEqualTo("Временный сбой, будет повторная попытка");
        server.verify();
    }

    @Test
    void sendsOnlyTheFiltersThatWereChosen() {
        server.expect(requestTo(HISTORY_URL + "?limit=20&status=FAILED"))
            .andRespond(withSuccess("{\"items\":[],\"nextCursor\":null}", MediaType.APPLICATION_JSON));

        client.listDeliveries("FAILED", null, null, 20);

        server.verify();
    }

    @Test
    void sendsAllParametersTogether() {
        server.expect(requestTo(HISTORY_URL + "?limit=50&status=FAILED&channel=EMAIL&cursor=42"))
            .andRespond(withSuccess("{\"items\":[],\"nextCursor\":null}", MediaType.APPLICATION_JSON));

        client.listDeliveries("FAILED", "EMAIL", 42L, 50);

        server.verify();
    }

    @Test
    void lastPageHasNoCursor() {
        server.expect(requestTo(HISTORY_URL + "?limit=20"))
            .andRespond(withSuccess("{\"items\":[],\"nextCursor\":null}", MediaType.APPLICATION_JSON));

        DeliveryHistoryPageDto page = client.listDeliveries(null, null, null, 20);

        assertThat(page.items()).isEmpty();
        assertThat(page.nextCursor()).isNull();
    }

    @Test
    void emptyBodyBecomesAnEmptyPage() {
        server.expect(requestTo(HISTORY_URL + "?limit=20")).andRespond(withSuccess());

        DeliveryHistoryPageDto page = client.listDeliveries(null, null, null, 20);

        assertThat(page.items()).isEmpty();
        assertThat(page.nextCursor()).isNull();
    }

    @Test
    void showsTheServersExplanationOfABadRequest() {
        server.expect(requestTo(HISTORY_URL + "?limit=20&status=DONE"))
            .andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
                .body(ApiErrorsTest.apiError(400, "Неизвестный статус доставки")));

        assertThatThrownBy(() -> client.listDeliveries("DONE", null, null, 20))
            .isInstanceOf(NotificationApiException.class)
            .hasMessage("Неизвестный статус доставки");
    }

    @Test
    void serverErrorShowsAGenericTextWithStatus() {
        server.expect(requestTo(HISTORY_URL + "?limit=20")).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThatThrownBy(() -> client.listDeliveries(null, null, null, 20))
            .hasMessage("Не удалось загрузить историю уведомлений: 500 INTERNAL_SERVER_ERROR");
    }

    @Test
    void networkFailureDoesNotLeakDetails() {
        ResponseCreator failure = request -> {
            throw new IOException("Connection refused: localhost/127.0.0.1:8085");
        };
        server.expect(requestTo(HISTORY_URL + "?limit=20")).andRespond(failure);

        assertThatThrownBy(() -> client.listDeliveries(null, null, null, 20))
            .hasMessage("Не удалось загрузить историю уведомлений: Сервис уведомлений недоступен");
    }
}
