package com.monitoring.notificationservice.delivery;

import com.monitoring.events.MonitorStatusEvent;
import org.springframework.stereotype.Component;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

@Component
public class AlertMessageFormatter {

    // Часовой пояс пользователя сервису неизвестен, поэтому время в UTC
    // с явной пометкой. Персональный часовой пояс — отдельное улучшение.
    private static final DateTimeFormatter TIME_FORMAT =
        DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss 'UTC'").withZone(ZoneOffset.UTC);

    // Telegram ограничивает сообщение 4096 символами; текст ошибки обрезаем
    // заранее, чтобы длинный стектрейс не превратил алерт в 400 Bad Request.
    private static final int MAX_DETAILS_LENGTH = 300;

    public String format(MonitorStatusEvent event) {
        StringBuilder text = new StringBuilder();
        // Для сбоя подпись "Причина", для остальных событий нейтральное "Подробности"
        String detailsLabel = "Подробности";

        switch (event.getEventType()) {
            case MONITOR_DOWN -> {
                text.append("🔴 Монитор недоступен");
                detailsLabel = "Причина";
            }
            case MONITOR_UP -> text.append("🟢 Монитор снова доступен");
            case SSL_EXPIRING -> text.append("🟠 Сертификат скоро истекает");
            case SSL_RENEWED -> text.append("🟢 Сертификат продлён, предупреждение снято");
            default -> text.append("ℹ️ Событие монитора: ").append(event.getEventType());
        }

        text.append('\n').append(event.getTargetUrl());

        String details = event.getDetails();
        if (details != null && !details.isBlank()) {
            text.append('\n').append(detailsLabel).append(": ").append(truncate(details));
        }

        text.append("\nВремя: ").append(TIME_FORMAT.format(event.getOccurredAt()));
        return text.toString();
    }

    private String truncate(String value) {
        return value.length() <= MAX_DETAILS_LENGTH ? value : value.substring(0, MAX_DETAILS_LENGTH) + "…";
    }
}
