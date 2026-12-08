package com.monitoring.webui.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Чтение писем из Mailpit через его HTTP API: так тест получает ссылку подтверждения, как это
 * сделал бы человек, открыв письмо. Если формат ответа Mailpit в вашей версии отличается,
 * править нужно только этот класс.
 */
final class Mailpit {

    private static final Pattern VERIFICATION_LINK =
        Pattern.compile("https?://\\S*?/verify-email\\?token=[A-Za-z0-9_-]+");

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final ObjectMapper json = new ObjectMapper();
    private final String baseUrl;

    Mailpit(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    boolean isReachable() {
        try {
            get("/api/v1/messages?limit=1");
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Ждёт письмо на адрес и возвращает ссылку подтверждения из него. */
    String waitForVerificationLink(String address, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            Optional<String> link = findVerificationLink(address);
            if (link.isPresent()) {
                return link.get();
            }
            sleep(500);
        }
        throw new AssertionError("Письмо для " + address + " не пришло в Mailpit за " + timeout.toSeconds()
            + " с: проверьте, что notification-service запущен и настроен на SMTP localhost:1025");
    }

    private Optional<String> findVerificationLink(String address) {
        for (JsonNode message : get("/api/v1/messages?limit=50").path("messages")) {
            if (!isSentTo(message, address)) {
                continue;
            }
            String text = get("/api/v1/message/" + message.path("ID").asText()).path("Text").asText();
            Matcher matcher = VERIFICATION_LINK.matcher(text);
            if (matcher.find()) {
                return Optional.of(matcher.group());
            }
        }
        return Optional.empty();
    }

    private static boolean isSentTo(JsonNode message, String address) {
        for (JsonNode recipient : message.path("To")) {
            if (address.equalsIgnoreCase(recipient.path("Address").asText())) {
                return true;
            }
        }
        return false;
    }

    private JsonNode get(String path) {
        try {
            HttpResponse<String> response = http.send(
                HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(Duration.ofSeconds(5)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new IllegalStateException("Mailpit ответил " + response.statusCode() + " на " + path);
            }
            return json.readTree(response.body());
        } catch (IOException e) {
            throw new IllegalStateException("Mailpit недоступен по адресу " + baseUrl + ": " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Ожидание письма прервано", e);
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Ожидание письма прервано", e);
        }
    }
}
