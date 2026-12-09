package com.monitoring.webui.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.web.client.RestClientResponseException;

import java.util.Optional;

/**
 * Что показать пользователю, когда сервис ответил ошибкой.
 * API core-api и notification-service возвращает ошибки в едином формате (ApiError): поле message
 * содержит текст, который сервер адресовал человеку ("Тип DNS-записи должен быть одним из: ...").
 * Показываем его ТОЛЬКО для ошибок клиента (4xx): для сбоев сервера (5xx) сервер скажет лишь
 * "Внутренняя ошибка сервера", а это не помощь, поэтому там остаётся наш общий текст с кодом ответа.
 */
final class ApiErrors {

    private static final ObjectMapper JSON = new ObjectMapper();

    // Сообщение длиннее этого не похоже на фразу для человека (скорее, чужая страница ошибки): не показываем
    private static final int MAX_MESSAGE_LENGTH = 300;

    private ApiErrors() {
    }

    /** Сообщение сервера для пользователя или пусто, если показать нечего. */
    static Optional<String> userMessage(RestClientResponseException error) {
        int status = error.getStatusCode().value();
        if (status < 400 || status >= 500) {
            return Optional.empty();
        }
        try {
            // Читаем БАЙТЫ, а не getResponseBodyAsString(): для application/json без указания кодировки
            // Spring декодирует тело как ISO-8859-1, и русский текст превращается в абракадабру.
            // Разбор JSON сам определяет UTF-8.
            JsonNode message = JSON.readTree(error.getResponseBodyAsByteArray()).path("message");
            if (!message.isTextual()) {
                return Optional.empty();
            }
            String text = message.asText().strip();
            if (text.isEmpty() || text.length() > MAX_MESSAGE_LENGTH) {
                return Optional.empty();
            }
            return Optional.of(text);
        } catch (Exception e) {
            // Не JSON (страница ошибки прокси, пустое тело): показать нечего
            return Optional.empty();
        }
    }

    /**
     * Фраза для пользователя: сообщение сервера (ошибки клиента) либо "действие: код ответа".
     * Тело ответа целиком не показывается никогда.
     */
    static String describe(String action, RestClientResponseException error) {
        return userMessage(error).orElse(action + ": " + error.getStatusCode());
    }
}
