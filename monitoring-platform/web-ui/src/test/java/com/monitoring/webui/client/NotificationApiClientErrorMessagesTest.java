package com.monitoring.webui.client;

import com.monitoring.webui.client.NotificationApiClient.EmailLinkInvalidException;
import com.monitoring.webui.client.NotificationApiClient.NotificationApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.web.client.RestClient;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

/** Что пользователь увидит, когда notification-service объясняет ошибку в едином формате ApiError. */
class NotificationApiClientErrorMessagesTest {

    private static final String BASE_URL = "http://notification.test";
    private static final String EMAIL_URL = BASE_URL + "/api/notification-channels/email";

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

    // ---------- привязка email ----------

    @Test
    void tooFrequentRequestShowsTheServersCooldownInsteadOfTheGenericMinute() {
        // Пауза между письмами задаётся настройкой сервера: пользователю нужно настоящее число
        server.expect(requestTo(EMAIL_URL))
            .andRespond(apiError(HttpStatus.TOO_MANY_REQUESTS, "Письмо уже отправлено. Повторить можно через 60 с"));

        assertThatThrownBy(() -> client.requestEmailVerification("alice@example.com"))
            .isInstanceOf(NotificationApiException.class)
            .hasMessage("Письмо уже отправлено. Повторить можно через 60 с");
    }

    @Test
    void invalidAddressShowsTheServersExplanation() {
        server.expect(requestTo(EMAIL_URL))
            .andRespond(apiError(HttpStatus.BAD_REQUEST, "Некорректный адрес электронной почты"));

        assertThatThrownBy(() -> client.requestEmailVerification("bad"))
            .hasMessage("Некорректный адрес электронной почты");
    }

    @Test
    void mailServerFailureKeepsTheFriendlyFallbackTextEvenIfTheServerSendsItsOwn() {
        // 502: текст сервера для 5xx не показывается, остаётся наша формулировка с советом повторить позже
        server.expect(requestTo(EMAIL_URL))
            .andRespond(apiError(HttpStatus.BAD_GATEWAY, "Не удалось отправить письмо подтверждения"));

        assertThatThrownBy(() -> client.requestEmailVerification("alice@example.com"))
            .hasMessage("Не удалось отправить письмо. Попробуйте позже");
    }

    // ---------- переключатель и отвязка ----------

    @Test
    void switchChangeShowsTheServersExplanationForClientErrors() {
        server.expect(requestTo(BASE_URL + "/api/notification-channels/telegram"))
            .andRespond(apiError(HttpStatus.BAD_REQUEST, "Некорректное тело запроса"));

        assertThatThrownBy(() -> client.setChannelEnabled("TELEGRAM", true))
            .hasMessage("Некорректное тело запроса");
    }

    @Test
    void missingChannelOnSwitchKeepsItsOwnWording() {
        server.expect(requestTo(BASE_URL + "/api/notification-channels/email"))
            .andRespond(apiError(HttpStatus.NOT_FOUND, "Канал не подключён"));

        assertThatThrownBy(() -> client.setChannelEnabled("EMAIL", true)).hasMessage("Канал не подключён");
    }

    @Test
    void forbiddenUnlinkShowsStatusWhenThereIsNoExplanation() {
        server.expect(requestTo(BASE_URL + "/api/notification-channels/email"))
            .andRespond(withStatus(HttpStatus.FORBIDDEN));

        assertThatThrownBy(() -> client.unlinkChannel("EMAIL"))
            .hasMessage("Не удалось отвязать канал: 403 FORBIDDEN");
    }

    @Test
    void unlinkOfAnAlreadyUnlinkedChannelIsStillSilent() {
        server.expect(requestTo(BASE_URL + "/api/notification-channels/email"))
            .andRespond(apiError(HttpStatus.NOT_FOUND, "Канал не подключён"));

        assertThatCode(() -> client.unlinkChannel("EMAIL")).doesNotThrowAnyException();
    }

    // ---------- подтверждение по ссылке ----------

    @Test
    void invalidLinkStaysInvalidLinkEvenWhenTheServerSendsItsOwnText() {
        server.expect(requestTo(BASE_URL + "/api/email-verification/confirm"))
            .andRespond(apiError(HttpStatus.NOT_FOUND, "Ссылка недействительна или устарела"));

        assertThatThrownBy(() -> client.confirmEmail("old"))
            .isInstanceOf(EmailLinkInvalidException.class)
            .hasMessage("Ссылка недействительна или устарела");
    }

    // ---------- чего пользователь видеть не должен ----------

    @Test
    void serverErrorsShowAGenericTextWithStatusNotTheBody() {
        server.expect(requestTo(BASE_URL + "/api/notification-channels"))
            .andRespond(apiError(HttpStatus.INTERNAL_SERVER_ERROR, "Внутренняя ошибка сервера"));

        assertThatThrownBy(() -> client.listChannels())
            .hasMessage("Не удалось загрузить каналы уведомлений: 500 INTERNAL_SERVER_ERROR");
    }

    @Test
    void networkFailureDoesNotLeakTheServiceAddressOrSocketDetails() {
        server.expect(requestTo(BASE_URL + "/api/notification-channels")).andRespond(networkFailure());

        assertThatThrownBy(() -> client.listChannels())
            .hasMessage("Не удалось загрузить каналы уведомлений: Сервис уведомлений недоступен");
    }

    @Test
    void networkFailureOnConfirmationDoesNotLeakDetailsEither() {
        server.expect(requestTo(BASE_URL + "/api/email-verification/confirm")).andRespond(networkFailure());

        assertThatThrownBy(() -> client.confirmEmail("link-token"))
            .hasMessage("Сервис уведомлений недоступен");
    }

    private static ResponseCreator apiError(HttpStatus status, String message) {
        return withStatus(status).contentType(MediaType.APPLICATION_JSON).body(ApiErrorsTest.apiError(status.value(), message));
    }

    private static ResponseCreator networkFailure() {
        return request -> {
            throw new IOException("Connection refused: localhost/127.0.0.1:8085");
        };
    }
}
