package com.monitoring.notificationservice.history;

import com.monitoring.notificationservice.delivery.DeliveryProperties;
import com.monitoring.notificationservice.history.DeliveryHistoryRepository.Row;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * История уведомлений глазами пользователя. Причина объясняется по СТАТУСУ и числу попыток,
 * а не по тексту ошибки: сырой текст (адреса внутренних сервисов, детали сокетов) наружу не отдаётся.
 */
@Service
public class DeliveryHistoryService {

    /** Запись истории. Порядковый номер (seq) наружу не отдаётся: он служит только курсором. */
    public record Item(UUID id, String channelType, String eventType, String targetUrl, String details,
                       Instant occurredAt, Instant createdAt, Instant finishedAt, String status, int attempts,
                       Instant nextAttemptAt, String reason) {
    }

    /** Страница истории; nextCursor пуст на последней странице. */
    public record Page(List<Item> items, Long nextCursor) {
    }

    private final DeliveryHistoryRepository repository;
    private final DeliveryProperties properties;

    public DeliveryHistoryService(DeliveryHistoryRepository repository, DeliveryProperties properties) {
        this.repository = repository;
        this.properties = properties;
    }

    public Page history(UUID userId, String status, String channelType, Long cursor, int limit) {
        // Запрашиваем на одну запись больше: так без отдельного подсчёта видно, есть ли следующая страница
        List<Row> rows = repository.findPage(userId, status, channelType, cursor, limit + 1);

        boolean hasMore = rows.size() > limit;
        List<Row> pageRows = hasMore ? rows.subList(0, limit) : rows;

        List<Item> items = pageRows.stream().map(this::toItem).toList();
        Long nextCursor = hasMore ? pageRows.get(pageRows.size() - 1).seq() : null;
        return new Page(items, nextCursor);
    }

    private Item toItem(Row row) {
        return new Item(row.id(), row.channelType(), row.eventType(), row.targetUrl(), row.details(),
            row.occurredAt(), row.createdAt(), row.finishedAt(), row.status(), row.attempts(),
            row.nextAttemptAt(), reason(row));
    }

    private String reason(Row row) {
        return switch (row.status()) {
            case "SENT" -> null;
            case "PENDING" -> {
                if (row.hasError()) {
                    yield "Временный сбой, будет повторная попытка";
                }
                // Попытка уже взята в работу, но результата ещё нет: attempts увеличивается при захвате
                yield row.attempts() > 0 ? "Отправляется" : "Ожидает отправки";
            }
            case "CANCELLED" -> "Канал был выключен или недоступен к моменту отправки";
            // FAILED бывает по двум причинам: повторы исчерпаны (попыток ровно максимум) либо сбой постоянный
            // (бот заблокирован, адрес отклонён): повторять бессмысленно, и канал помечен неисправным
            case "FAILED" -> row.attempts() >= properties.maxAttempts()
                ? "Не удалось доставить за " + row.attempts() + " попыток"
                : "Получатель недоступен: канал помечен неисправным. Проверьте его в настройках";
            default -> null;
        };
    }
}
