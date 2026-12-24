package com.monitoring.webui.client;

import com.monitoring.webui.client.dto.CreateMonitorRequestDto;
import com.monitoring.webui.client.dto.MonitorDto;
import com.monitoring.webui.client.dto.UpdateMonitorRequestDto;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.util.List;
import java.util.UUID;

@Component
public class CoreApiClient {

    // Для сетевых сбоев сырой текст исключения пользователю не показываем: в нём адрес сервиса и детали сокета
    private static final String UNAVAILABLE = "core-api недоступен";

    private final RestClient restClient;
    private final AccessTokenProvider accessTokenProvider;

    public CoreApiClient(
            @Value("${api-gateway.base-url}") String coreApiBaseUrl,
            RestClient.Builder restClientBuilder,
            AccessTokenProvider accessTokenProvider,
            Tracer tracer,
            Propagator propagator) {
        // Билдер выдаёт Spring (а не RestClient.builder()): только он подключает
        // трассировку и передаёт заголовок traceparent в исходящих запросах
        this.restClient = restClientBuilder
            .baseUrl(coreApiBaseUrl)
            .requestInterceptor((request, body, execution) -> {
                if (tracer != null && propagator != null) {
                    Span currentSpan = tracer.currentSpan();
                    if (currentSpan != null) {
                        propagator.inject(currentSpan.context(), request.getHeaders(),
                            (headers, key, value) -> headers.set(key, value));
                        org.slf4j.LoggerFactory.getLogger(CoreApiClient.class)
                            .info("injecting traceId={} into outgoing request {}",
                                currentSpan.context().traceId(), request.getURI());
                    } else {
                        org.slf4j.LoggerFactory.getLogger(CoreApiClient.class)
                            .warn("no current trace span - trace context not propagated");
                    }
                }
                return execution.execute(request, body);
            })
            .build();
        this.accessTokenProvider = accessTokenProvider;
    }

    public List<MonitorDto> listMonitors() {
        try {
            List<MonitorDto> monitors = restClient.get()
                .uri("/api/monitors")
                .headers(h -> h.setBearerAuth(currentAccessToken()))
                .retrieve()
                .body(new ParameterizedTypeReference<>() {
                });
            return monitors == null ? List.of() : monitors;
        } catch (RestClientResponseException e) {
            throw new CoreApiException(ApiErrors.describe("Не удалось загрузить список мониторов", e), e);
        } catch (RestClientException e) {
            // RestClientException — общий родитель и для сетевых сбоев (ResourceAccessException, если
            // core-api недоступен: connection refused, таймаут). Ловить нужно оба случая: необработанное
            // исключение здесь роняет Vaadin UI-сессию целиком (симптом "Connection lost" в браузере),
            // а не просто показывает нормальную ошибку.
            throw new CoreApiException("Не удалось загрузить список мониторов: " + UNAVAILABLE, e);
        }
    }

    public MonitorDto createMonitor(CreateMonitorRequestDto request) {
        try {
            return restClient.post()
                .uri("/api/monitors")
                .headers(h -> h.setBearerAuth(currentAccessToken()))
                .body(request)
                .retrieve()
                .body(MonitorDto.class);
        } catch (RestClientResponseException e) {
            if (e.getStatusCode() == HttpStatusCode.valueOf(402)) {
                // 402 Payment Required — именно этот код возвращает
                // MonitorService.createMonitor() в core-api при достижении
                // лимита FREE-плана: для него у интерфейса своя формулировка с призывом к действию.
                throw new CoreApiException(
                    "Достигнут лимит FREE-плана. Оформите PRO для увеличения лимита.", e);
            }
            // Остальные ошибки клиента (например, адрес не прошёл проверку на сервере) объясняет сам сервер
            throw new CoreApiException(ApiErrors.describe("Не удалось создать монитор", e), e);
        } catch (RestClientException e) {
            // Сетевой сбой (core-api недоступен, таймаут) — отдельно от
            // HTTP-ошибок выше. Порядок catch-блоков важен: этот блок ловит
            // всё, что не поймал предыдущий (RestClientResponseException —
            // его подкласс).
            throw new CoreApiException(UNAVAILABLE, e);
        }
    }

    public MonitorDto updateMonitor(UUID id, UpdateMonitorRequestDto request) {
        try {
            return restClient.put()
                .uri("/api/monitors/{id}", id)
                .headers(h -> h.setBearerAuth(currentAccessToken()))
                .body(request)
                .retrieve()
                .body(MonitorDto.class);
        } catch (RestClientResponseException e) {
            if (e.getStatusCode() == HttpStatusCode.valueOf(404)) {
                throw new CoreApiException("Монитор не найден или уже удалён", e);
            }
            throw new CoreApiException(ApiErrors.describe("Не удалось обновить монитор", e), e);
        } catch (RestClientException e) {
            throw new CoreApiException(UNAVAILABLE, e);
        }
    }

    public void deleteMonitor(UUID id) {
        try {
            restClient.delete()
                .uri("/api/monitors/{id}", id)
                .headers(h -> h.setBearerAuth(currentAccessToken()))
                .retrieve()
                .toBodilessEntity();
        } catch (RestClientResponseException e) {
            if (e.getStatusCode() == HttpStatusCode.valueOf(404)) {
                // Монитор уже удалён (например, в другой вкладке) —
                // для пользователя результат идентичен успешному удалению,
                // нет смысла показывать это как ошибку.
                return;
            }
            throw new CoreApiException(ApiErrors.describe("Не удалось удалить монитор", e), e);
        } catch (RestClientException e) {
            throw new CoreApiException(UNAVAILABLE, e);
        }
    }

    private String currentAccessToken() {
        return accessTokenProvider.currentAccessToken();
    }

    public static class CoreApiException extends RuntimeException {
        public CoreApiException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
