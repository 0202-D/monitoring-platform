package com.monitoring.webui.client.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Зеркалирует DeliveryHistoryService.Item из notification-service. Причина (reason) сформулирована
 * сервером для человека; сырого текста ошибки здесь нет намеренно.
 */
public record DeliveryHistoryItemDto(UUID id, String channelType, String eventType, String targetUrl, String details,
                                     Instant occurredAt, Instant createdAt, Instant finishedAt, String status,
                                     int attempts, Instant nextAttemptAt, String reason) {
}
