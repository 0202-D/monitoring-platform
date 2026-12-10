package com.monitoring.notificationservice.history;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/notification-deliveries")
public class DeliveryHistoryController {

    private static final Set<String> STATUSES = Set.of("PENDING", "SENT", "FAILED", "CANCELLED");
    private static final Set<String> CHANNELS = Set.of("TELEGRAM", "EMAIL");
    private static final int MAX_LIMIT = 100;

    private final DeliveryHistoryService historyService;

    public DeliveryHistoryController(DeliveryHistoryService historyService) {
        this.historyService = historyService;
    }

    /**
     * История уведомлений ТЕКУЩЕГО пользователя: его идентификатор берётся из токена, а не из запроса,
     * поэтому чужие записи недоступны ни при каких параметрах.
     */
    @GetMapping
    public DeliveryHistoryService.Page history(@AuthenticationPrincipal Jwt jwt,
                                               @RequestParam(name = "status", required = false) String status,
                                               @RequestParam(name = "channel", required = false) String channel,
                                               @RequestParam(name = "cursor", required = false) Long cursor,
                                               @RequestParam(name = "limit", defaultValue = "20") int limit) {
        if (cursor != null && cursor <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Некорректный курсор");
        }
        return historyService.history(
            UUID.fromString(jwt.getSubject()),
            normalize(status, STATUSES, "Неизвестный статус доставки"),
            normalize(channel, CHANNELS, "Неизвестный канал"),
            cursor,
            // Слишком большой запрос не ошибка, а просьба "дайте побольше": ограничиваем, не отказываем
            Math.max(1, Math.min(limit, MAX_LIMIT)));
    }

    /** Пустое значение означает "без фильтра"; регистр не важен; неизвестное значение отклоняется. */
    private static String normalize(String value, Set<String> allowed, String message) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.strip().toUpperCase(Locale.ROOT);
        if (!allowed.contains(normalized)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
        }
        return normalized;
    }
}
