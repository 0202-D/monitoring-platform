package com.monitoring.webui.client;

import com.monitoring.webui.client.NotificationApiClient.EmailLinkInvalidException;
import com.monitoring.webui.client.NotificationApiClient.NotificationApiException;
import com.monitoring.webui.client.dto.ChannelDto;
import com.monitoring.webui.client.dto.EmailConfirmedDto;
import com.monitoring.webui.client.dto.EmailVerificationDto;
import com.monitoring.webui.client.dto.TelegramLinkDto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class NotificationApiClientTest {

    private static final String BASE_URL = "http://notification.test";

    private AccessTokenProvider tokenProvider;
    private MockRestServiceServer server;
    private NotificationApiClient client;

    @BeforeEach
    void setUp() {
        tokenProvider = mock(AccessTokenProvider.class);
        when(tokenProvider.currentAccessToken()).thenReturn("test-token");

        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new NotificationApiClient(BASE_URL, builder, tokenProvider, null, null);
    }

    // ---------- список каналов ----------

    @Test
    void listChannelsMapsAllFields() {
        server.expect(requestTo(BASE_URL + "/api/notification-channels"))
            .andExpect(method(HttpMethod.GET))
            .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer test-token"))
            .andRespond(withSuccess("""
                [
                  {"channelType":"TELEGRAM","enabled":true,"status":"ACTIVE","statusReason":null,
                   "active":true,"destinationHint":null,"createdAt":"2026-01-01T00:00:00Z"},
                  {"channelType":"EMAIL","enabled":true,"status":"PENDING_VERIFICATION","statusReason":null,
                   "active":false,"destinationHint":"a***@example.com","createdAt":"2026-01-02T00:00:00Z"}
                ]
                """, MediaType.APPLICATION_JSON));

        List<ChannelDto> channels = client.listChannels();

        assertThat(channels).hasSize(2);
        assertThat(channels.get(0).channelType()).isEqualTo("TELEGRAM");
        assertThat(channels.get(0).active()).isTrue();
        assertThat(channels.get(1).status()).isEqualTo("PENDING_VERIFICATION");
        assertThat(channels.get(1).destinationHint()).isEqualTo("a***@example.com");
        assertThat(channels.get(1).createdAt()).isEqualTo(Instant.parse("2026-01-02T00:00:00Z"));
    }

    @Test
    void listChannelsReturnsEmptyListForEmptyBody() {
        server.expect(requestTo(BASE_URL + "/api/notification-channels")).andRespond(withSuccess());

        assertThat(client.listChannels()).isEmpty();
    }

    @Test
    void listChannelsWrapsFailuresInNotificationApiException() {
        server.expect(requestTo(BASE_URL + "/api/notification-channels"))
            .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThatThrownBy(() -> client.listChannels())
            .isInstanceOf(NotificationApiException.class)
            .hasMessageContaining("Не удалось загрузить каналы уведомлений");
    }

    // ---------- Telegram ----------

    @Test
    void createTelegramLinkReturnsLinkAndExpiry() {
        server.expect(requestTo(BASE_URL + "/api/notification-channels/telegram/link"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer test-token"))
            .andRespond(withSuccess("{\"url\":\"https://t.me/bot?start=abc\",\"expiresAt\":\"2026-01-01T00:10:00Z\"}",
                MediaType.APPLICATION_JSON));

        TelegramLinkDto link = client.createTelegramLink();

        assertThat(link.url()).isEqualTo("https://t.me/bot?start=abc");
        assertThat(link.expiresAt()).isEqualTo(Instant.parse("2026-01-01T00:10:00Z"));
    }

    @Test
    void createTelegramLinkRejectsEmptyResponse() {
        server.expect(requestTo(BASE_URL + "/api/notification-channels/telegram/link")).andRespond(withSuccess());

        assertThatThrownBy(() -> client.createTelegramLink())
            .isInstanceOf(NotificationApiException.class)
            .hasMessageContaining("пустой ответ");
    }

    @Test
    void unlinkTelegramTreatsAlreadyUnlinkedAsSuccess() {
        server.expect(requestTo(BASE_URL + "/api/notification-channels/telegram"))
            .andExpect(method(HttpMethod.DELETE))
            .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThatCode(() -> client.unlinkTelegram()).doesNotThrowAnyException();
    }

    @Test
    void unlinkTelegramReportsOtherErrors() {
        server.expect(requestTo(BASE_URL + "/api/notification-channels/telegram"))
            .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThatThrownBy(() -> client.unlinkTelegram())
            .isInstanceOf(NotificationApiException.class)
            .hasMessageContaining("Не удалось отключить Telegram");
    }

    // ---------- переключатель канала ----------

    @Test
    void setChannelEnabledSendsLowerCaseTypeAndFlag() {
        server.expect(requestTo(BASE_URL + "/api/notification-channels/telegram"))
            .andExpect(method(HttpMethod.PUT))
            .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer test-token"))
            .andExpect(content().json("{\"enabled\":false}"))
            .andRespond(withSuccess());

        client.setChannelEnabled("TELEGRAM", false);

        server.verify();
    }

    @Test
    void setChannelEnabledExplainsMissingChannel() {
        server.expect(requestTo(BASE_URL + "/api/notification-channels/email"))
            .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThatThrownBy(() -> client.setChannelEnabled("EMAIL", true))
            .isInstanceOf(NotificationApiException.class)
            .hasMessage("Канал не подключён");
    }

    @Test
    void setChannelEnabledReportsOtherErrors() {
        server.expect(requestTo(BASE_URL + "/api/notification-channels/email"))
            .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThatThrownBy(() -> client.setChannelEnabled("EMAIL", true))
            .isInstanceOf(NotificationApiException.class)
            .hasMessageContaining("Не удалось изменить настройку");
    }

    // ---------- привязка email ----------

    @Test
    void requestEmailVerificationSendsAddressAndReturnsMaskedHint() {
        server.expect(requestTo(BASE_URL + "/api/notification-channels/email"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer test-token"))
            .andExpect(content().json("{\"address\":\"alice@example.com\"}"))
            .andRespond(withStatus(HttpStatus.ACCEPTED).contentType(MediaType.APPLICATION_JSON)
                .body("{\"destinationHint\":\"a***@example.com\",\"expiresAt\":\"2026-01-02T00:00:00Z\"}"));

        EmailVerificationDto result = client.requestEmailVerification("alice@example.com");

        assertThat(result.destinationHint()).isEqualTo("a***@example.com");
        assertThat(result.expiresAt()).isEqualTo(Instant.parse("2026-01-02T00:00:00Z"));
    }

    /** Сервер не отдаёт текст ошибки (так настроен Spring Boot), поэтому клиент объясняет по коду ответа. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "400 | Некорректный адрес электронной почты",
        "429 | Письмо уже отправлено. Повторить можно через минуту",
        "502 | Не удалось отправить письмо. Попробуйте позже",
        "500 | Не удалось указать адрес: 500"
    })
    void requestEmailVerificationExplainsErrorByStatusCode(int status, String expectedMessage) {
        server.expect(requestTo(BASE_URL + "/api/notification-channels/email"))
            .andRespond(withStatus(HttpStatusCode.valueOf(status)));

        assertThatThrownBy(() -> client.requestEmailVerification("alice@example.com"))
            .isInstanceOf(NotificationApiException.class)
            .hasMessageContaining(expectedMessage);
    }

    @Test
    void requestEmailVerificationRejectsEmptyResponse() {
        server.expect(requestTo(BASE_URL + "/api/notification-channels/email"))
            .andRespond(withStatus(HttpStatus.ACCEPTED));

        assertThatThrownBy(() -> client.requestEmailVerification("alice@example.com"))
            .isInstanceOf(NotificationApiException.class)
            .hasMessageContaining("пустой ответ");
    }

    @Test
    void requestEmailVerificationReportsUnreachableService() {
        server.expect(requestTo(BASE_URL + "/api/notification-channels/email")).andRespond(networkFailure());

        assertThatThrownBy(() -> client.requestEmailVerification("alice@example.com"))
            .isInstanceOf(NotificationApiException.class)
            .hasMessageContaining("Сервис уведомлений недоступен");
    }

    // ---------- отвязка любого канала ----------

    @Test
    void unlinkChannelSendsDeleteWithLowerCaseType() {
        server.expect(requestTo(BASE_URL + "/api/notification-channels/email"))
            .andExpect(method(HttpMethod.DELETE))
            .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer test-token"))
            .andRespond(withStatus(HttpStatus.NO_CONTENT));

        client.unlinkChannel("EMAIL");

        server.verify();
    }

    @Test
    void unlinkChannelTreatsAlreadyUnlinkedAsSuccess() {
        server.expect(requestTo(BASE_URL + "/api/notification-channels/email"))
            .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThatCode(() -> client.unlinkChannel("EMAIL")).doesNotThrowAnyException();
    }

    @Test
    void unlinkChannelReportsOtherErrors() {
        server.expect(requestTo(BASE_URL + "/api/notification-channels/email"))
            .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThatThrownBy(() -> client.unlinkChannel("EMAIL"))
            .isInstanceOf(NotificationApiException.class)
            .hasMessageContaining("Не удалось отвязать канал");
    }

    // ---------- подтверждение адреса по ссылке (публичный эндпоинт) ----------

    @Test
    void confirmEmailNeverSendsTheUsersAccessToken() {
        // Страница подтверждения открывается без входа: токена пользователя нет и быть не должно.
        // Учётными данными служит одноразовый токен из ссылки в письме.
        server.expect(requestTo(BASE_URL + "/api/email-verification/confirm"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(headerDoesNotExist(HttpHeaders.AUTHORIZATION))
            .andExpect(content().json("{\"token\":\"link-token\"}"))
            .andRespond(withSuccess("{\"destinationHint\":\"a***@example.com\"}", MediaType.APPLICATION_JSON));

        EmailConfirmedDto confirmed = client.confirmEmail("link-token");

        assertThat(confirmed.destinationHint()).isEqualTo("a***@example.com");
        verifyNoInteractions(tokenProvider);
        server.verify();
    }

    @Test
    void confirmEmailReportsInvalidLinkSeparatelyFromOtherErrors() {
        server.expect(requestTo(BASE_URL + "/api/email-verification/confirm"))
            .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThatThrownBy(() -> client.confirmEmail("expired"))
            .isInstanceOf(EmailLinkInvalidException.class)
            .hasMessage("Ссылка недействительна или устарела");
    }

    @Test
    void confirmEmailTreatsServerErrorAsGenericFailureNotInvalidLink() {
        // Сбой сервера не должен выглядеть как "ссылка недействительна": человек решит, что ссылка сгорела
        server.expect(requestTo(BASE_URL + "/api/email-verification/confirm"))
            .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThatThrownBy(() -> client.confirmEmail("link-token"))
            .isInstanceOf(NotificationApiException.class)
            .isNotInstanceOf(EmailLinkInvalidException.class)
            .hasMessageContaining("Не удалось подтвердить адрес");
    }

    @Test
    void confirmEmailRejectsEmptyResponse() {
        server.expect(requestTo(BASE_URL + "/api/email-verification/confirm")).andRespond(withSuccess());

        assertThatThrownBy(() -> client.confirmEmail("link-token"))
            .isInstanceOf(NotificationApiException.class)
            .hasMessageContaining("пустой ответ");
    }

    @Test
    void confirmEmailReportsUnreachableService() {
        server.expect(requestTo(BASE_URL + "/api/email-verification/confirm")).andRespond(networkFailure());

        assertThatThrownBy(() -> client.confirmEmail("link-token"))
            .isInstanceOf(NotificationApiException.class)
            .isNotInstanceOf(EmailLinkInvalidException.class)
            .hasMessageContaining("Сервис уведомлений недоступен");
    }

    private static ResponseCreator networkFailure() {
        return request -> {
            throw new IOException("connection refused");
        };
    }
}
