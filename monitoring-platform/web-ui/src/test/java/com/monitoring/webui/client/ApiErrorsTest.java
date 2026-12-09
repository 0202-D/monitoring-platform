package com.monitoring.webui.client;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClientResponseException;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class ApiErrorsTest {

    private static final String VALIDATION_MESSAGE = "Тип DNS-записи должен быть одним из: A, AAAA, CNAME, MX, NS, TXT";

    @Test
    void returnsTheServersExplanationOfAClientError() {
        RestClientResponseException error = clientError(HttpStatus.BAD_REQUEST, apiError(400, VALIDATION_MESSAGE));

        assertThat(ApiErrors.userMessage(error)).contains(VALIDATION_MESSAGE);
    }

    @Test
    void russianTextSurvivesWhenTheResponseHasNoCharsetInItsContentType() {
        // Ответ application/json без charset: Spring декодировал бы тело как ISO-8859-1 и получилась бы
        // абракадабра. Тело читается как байты, поэтому русский текст остаётся целым
        RestClientResponseException error = new HttpClientErrorException(HttpStatus.BAD_REQUEST, "Bad Request",
            new HttpHeaders(), apiError(400, "Адрес не должен содержать пробелов").getBytes(StandardCharsets.UTF_8), null);

        assertThat(ApiErrors.userMessage(error)).contains("Адрес не должен содержать пробелов");
    }

    @Test
    void trimsWhitespaceAroundTheMessage() {
        RestClientResponseException error = clientError(HttpStatus.BAD_REQUEST, apiError(400, "  Слишком коротко  "));

        assertThat(ApiErrors.userMessage(error)).contains("Слишком коротко");
    }

    @ParameterizedTest
    @EnumSource(value = HttpStatus.class, names = {"BAD_REQUEST", "CONFLICT", "TOO_MANY_REQUESTS", "UNPROCESSABLE_ENTITY"})
    void acceptsClientErrorsThatTheServerExplained(HttpStatus status) {
        RestClientResponseException error = clientError(status, apiError(status.value(), "Объяснение сервера"));

        assertThat(ApiErrors.userMessage(error)).contains("Объяснение сервера");
    }

    @ParameterizedTest
    @EnumSource(value = HttpStatus.class, names = {"INTERNAL_SERVER_ERROR", "BAD_GATEWAY", "SERVICE_UNAVAILABLE"})
    void neverShowsTheTextOfServerErrors(HttpStatus status) {
        // "Внутренняя ошибка сервера" человеку ничего не объясняет: вместо неё общий текст с кодом ответа
        RestClientResponseException error = new HttpServerErrorException(status, status.getReasonPhrase(),
            new HttpHeaders(), apiError(status.value(), "Внутренняя ошибка сервера").getBytes(StandardCharsets.UTF_8), null);

        assertThat(ApiErrors.userMessage(error)).isEmpty();
    }

    @Test
    void ignoresBodiesThatAreNotJson() {
        // Страница ошибки прокси или балансировщика
        RestClientResponseException error = clientError(HttpStatus.BAD_REQUEST, "<html><body>400 Bad Request</body></html>");

        assertThat(ApiErrors.userMessage(error)).isEmpty();
    }

    @Test
    void ignoresEmptyBodies() {
        assertThat(ApiErrors.userMessage(clientError(HttpStatus.BAD_REQUEST, ""))).isEmpty();
    }

    @Test
    void ignoresBodiesWithoutMessage() {
        assertThat(ApiErrors.userMessage(clientError(HttpStatus.NOT_FOUND, "{\"status\":404}"))).isEmpty();
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
        "{\"message\":null}", "{\"message\":42}", "{\"message\":{\"text\":\"x\"}}", "{\"message\":\"   \"}", "[]", "\"text\""})
    void ignoresMessagesThatAreNotUsableText(String body) {
        assertThat(ApiErrors.userMessage(clientError(HttpStatus.BAD_REQUEST, body))).isEmpty();
    }

    @Test
    void ignoresVeryLongMessagesThatAreNotAPhraseForAPerson() {
        RestClientResponseException error = clientError(HttpStatus.BAD_REQUEST, apiError(400, "x".repeat(301)));

        assertThat(ApiErrors.userMessage(error)).isEmpty();
    }

    @Test
    void describeUsesTheServersExplanationWhenThereIsOne() {
        RestClientResponseException error = clientError(HttpStatus.BAD_REQUEST, apiError(400, VALIDATION_MESSAGE));

        assertThat(ApiErrors.describe("Не удалось создать монитор", error)).isEqualTo(VALIDATION_MESSAGE);
    }

    @Test
    void describeFallsBackToActionAndStatusAndNeverShowsTheBody() {
        RestClientResponseException error = new HttpServerErrorException(HttpStatus.INTERNAL_SERVER_ERROR, "Server Error",
            new HttpHeaders(), apiError(500, "Внутренняя ошибка сервера").getBytes(StandardCharsets.UTF_8), null);

        String text = ApiErrors.describe("Не удалось создать монитор", error);

        assertThat(text).isEqualTo("Не удалось создать монитор: 500 INTERNAL_SERVER_ERROR");
        assertThat(text).doesNotContain("timestamp").doesNotContain("{");
    }

    private static RestClientResponseException clientError(HttpStatus status, String body) {
        return new HttpClientErrorException(status, status.getReasonPhrase(), new HttpHeaders(),
            body.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
    }

    static String apiError(int status, String message) {
        return "{\"timestamp\":\"2026-01-01T00:00:00Z\",\"status\":" + status + ",\"error\":\"Error\","
            + "\"message\":\"" + message + "\",\"path\":\"/api/x\",\"errors\":[]}";
    }
}
