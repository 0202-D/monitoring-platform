package com.monitoring.webui.client;

import com.monitoring.webui.client.dto.ChannelDto;
import com.monitoring.webui.client.dto.DeliveryHistoryPageDto;
import com.monitoring.webui.client.dto.EmailConfirmedDto;
import com.monitoring.webui.client.dto.EmailVerificationDto;
import com.monitoring.webui.client.dto.TelegramLinkDto;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

@Component
public class NotificationApiClient {

    // Для сетевых сбоев сырой текст исключения пользователю не показываем: в нём адрес сервиса и детали сокета
    private static final String UNAVAILABLE = "Сервис уведомлений недоступен";

    private final RestClient restClient;
    private final AccessTokenProvider accessTokenProvider;

    public NotificationApiClient(
            @Value("${api-gateway.base-url}") String baseUrl,
            RestClient.Builder restClientBuilder,
            AccessTokenProvider accessTokenProvider,
            Tracer tracer,
            Propagator propagator) {
        this.restClient = restClientBuilder
            .baseUrl(baseUrl)
            .requestInterceptor((request, body, execution) -> {
                if (tracer != null && propagator != null) {
                    Span currentSpan = tracer.currentSpan();
                    if (currentSpan != null) {
                        propagator.inject(currentSpan.context(), request.getHeaders(),
                            (headers, key, value) -> headers.set(key, value));
                        org.slf4j.LoggerFactory.getLogger(NotificationApiClient.class)
                            .info("injecting traceId={} into outgoing request {}",
                                currentSpan.context().traceId(), request.getURI());
                    } else {
                        org.slf4j.LoggerFactory.getLogger(NotificationApiClient.class)
                            .warn("no current trace span - trace context not propagated");
                    }
                }
                return execution.execute(request, body);
            })
            .build();
        this.accessTokenProvider = accessTokenProvider;
    }

    public List<ChannelDto> listChannels() {
        try {
            List<ChannelDto> channels = restClient.get()
                .uri("/api/notification-channels")
                .headers(h -> h.setBearerAuth(accessTokenProvider.currentAccessToken()))
                .retrieve()
                .body(new ParameterizedTypeReference<>() {
                });
            return channels == null ? List.of() : channels;
        } catch (RestClientResponseException e) {
            throw new NotificationApiException(ApiErrors.describe("Не удалось загрузить каналы уведомлений", e), e);
        } catch (RestClientException e) {
            throw new NotificationApiException("Не удалось загрузить каналы уведомлений: " + UNAVAILABLE, e);
        }
    }

    public TelegramLinkDto createTelegramLink() {
        try {
            TelegramLinkDto link = restClient.post()
                .uri("/api/notification-channels/telegram/link")
                .headers(h -> h.setBearerAuth(accessTokenProvider.currentAccessToken()))
                .retrieve()
                .body(TelegramLinkDto.class);
            if (link == null) {
                throw new NotificationApiException("Сервис уведомлений вернул пустой ответ", null);
            }
            return link;
        } catch (RestClientResponseException e) {
            throw new NotificationApiException(ApiErrors.describe("Не удалось создать ссылку для Telegram", e), e);
        } catch (RestClientException e) {
            throw new NotificationApiException("Не удалось создать ссылку для Telegram: " + UNAVAILABLE, e);
        }
    }

    public void unlinkTelegram() {
        try {
            restClient.delete()
                .uri("/api/notification-channels/telegram")
                .headers(h -> h.setBearerAuth(accessTokenProvider.currentAccessToken()))
                .retrieve()
                .toBodilessEntity();
        } catch (RestClientResponseException e) {
            if (e.getStatusCode() == HttpStatusCode.valueOf(404)) {
                // Уже отключён (например, в другой вкладке): для пользователя
                // результат тот же, что и при успешном отключении.
                return;
            }
            throw new NotificationApiException(ApiErrors.describe("Не удалось отключить Telegram", e), e);
        } catch (RestClientException e) {
            throw new NotificationApiException("Не удалось отключить Telegram: " + UNAVAILABLE, e);
        }
    }

    public static class NotificationApiException extends RuntimeException {
        public NotificationApiException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public void setChannelEnabled(String channelType, boolean enabled) {
        try {
            restClient.put()
                    .uri("/api/notification-channels/{type}", channelType.toLowerCase(Locale.ROOT))
                    .headers(h -> h.setBearerAuth(accessTokenProvider.currentAccessToken()))
                    .body(Map.of("enabled", enabled))
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException e) {
            if (e.getStatusCode() == HttpStatusCode.valueOf(404)) {
                throw new NotificationApiException("Канал не подключён", e);
            }
            throw new NotificationApiException(ApiErrors.describe("Не удалось изменить настройку", e), e);
        } catch (RestClientException e) {
            throw new NotificationApiException("Не удалось изменить настройку: " + UNAVAILABLE, e);
        }
    }

    public EmailVerificationDto requestEmailVerification(String address) {
        try {
            EmailVerificationDto result = restClient.post()
                    .uri("/api/notification-channels/email")
                    .headers(h -> h.setBearerAuth(accessTokenProvider.currentAccessToken()))
                    .body(Map.of("address", address))
                    .retrieve()
                    .body(EmailVerificationDto.class);
            if (result == null) {
                throw new NotificationApiException("Сервис уведомлений вернул пустой ответ", null);
            }
            return result;
        } catch (RestClientResponseException e) {
            // Сообщение сервера точнее общего ("повторить можно через 60 с", а не "через минуту"):
            // оно берётся из настроек сервера. Если его нет, объясняем по коду ответа.
            Optional<String> serverMessage = ApiErrors.userMessage(e);
            if (serverMessage.isPresent()) {
                throw new NotificationApiException(serverMessage.get(), e);
            }
            int status = e.getStatusCode().value();
            if (status == 400) {
                throw new NotificationApiException("Некорректный адрес электронной почты", e);
            }
            if (status == 429) {
                throw new NotificationApiException("Письмо уже отправлено. Повторить можно через минуту", e);
            }
            if (status == 502) {
                throw new NotificationApiException("Не удалось отправить письмо. Попробуйте позже", e);
            }
            throw new NotificationApiException("Не удалось указать адрес: " + e.getStatusCode(), e);
        } catch (RestClientException e) {
            throw new NotificationApiException(UNAVAILABLE, e);
        }
    }

    /** Отвязка канала любого типа (telegram, email). Уже отвязанный канал не считается ошибкой. */
    public void unlinkChannel(String channelType) {
        try {
            restClient.delete()
                    .uri("/api/notification-channels/{type}", channelType.toLowerCase(Locale.ROOT))
                    .headers(h -> h.setBearerAuth(accessTokenProvider.currentAccessToken()))
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException e) {
            if (e.getStatusCode() == HttpStatusCode.valueOf(404)) {
                return;
            }
            throw new NotificationApiException(ApiErrors.describe("Не удалось отвязать канал", e), e);
        } catch (RestClientException e) {
            throw new NotificationApiException("Не удалось отвязать канал: " + UNAVAILABLE, e);
        }
    }

    /**
     * Подтверждение адреса по ссылке из письма. Эндпоинт публичный, поэтому токен пользователя
     * НЕ прикладывается: страница открывается без входа, учётными данными служит сам токен ссылки.
     */
    public EmailConfirmedDto confirmEmail(String token) {
        try {
            EmailConfirmedDto result = restClient.post()
                    .uri("/api/email-verification/confirm")
                    .body(Map.of("token", token))
                    .retrieve()
                    .body(EmailConfirmedDto.class);
            if (result == null) {
                throw new NotificationApiException("Сервис уведомлений вернул пустой ответ", null);
            }
            return result;
        } catch (RestClientResponseException e) {
            if (e.getStatusCode() == HttpStatusCode.valueOf(404)) {
                throw new EmailLinkInvalidException(e);
            }
            throw new NotificationApiException(ApiErrors.describe("Не удалось подтвердить адрес", e), e);
        } catch (RestClientException e) {
            throw new NotificationApiException(UNAVAILABLE, e);
        }
    }

    /** Ссылка подтверждения недействительна: устарела, уже использована или не существует. */
    public static class EmailLinkInvalidException extends NotificationApiException {
        public EmailLinkInvalidException(Throwable cause) {
            super("Ссылка недействительна или устарела", cause);
        }
    }

    /** Страница истории уведомлений текущего пользователя. Фильтры необязательны (null = без фильтра). */
    public DeliveryHistoryPageDto listDeliveries(String status, String channel, Long cursor, int limit) {
        try {
            DeliveryHistoryPageDto page = restClient.get()
                    .uri(uri -> {
                        uri.path("/api/notification-deliveries").queryParam("limit", limit);
                        if (status != null) {
                            uri.queryParam("status", status);
                        }
                        if (channel != null) {
                            uri.queryParam("channel", channel);
                        }
                        if (cursor != null) {
                            uri.queryParam("cursor", cursor);
                        }
                        return uri.build();
                    })
                    .headers(h -> h.setBearerAuth(accessTokenProvider.currentAccessToken()))
                    .retrieve()
                    .body(DeliveryHistoryPageDto.class);
            if (page == null || page.items() == null) {
                return new DeliveryHistoryPageDto(List.of(), page == null ? null : page.nextCursor());
            }
            return page;
        } catch (RestClientResponseException e) {
            throw new NotificationApiException(ApiErrors.describe("Не удалось загрузить историю уведомлений", e), e);
        } catch (RestClientException e) {
            throw new NotificationApiException("Не удалось загрузить историю уведомлений: " + UNAVAILABLE, e);
        }
    }
}
