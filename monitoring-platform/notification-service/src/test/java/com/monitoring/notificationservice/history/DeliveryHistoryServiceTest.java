package com.monitoring.notificationservice.history;

import com.monitoring.notificationservice.delivery.DeliveryProperties;
import com.monitoring.notificationservice.history.DeliveryHistoryRepository.Row;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DeliveryHistoryServiceTest {

    private static final UUID USER_ID = UUID.fromString("e754da5a-9fb3-47e2-b1f3-68d6163ecc45");

    private final DeliveryHistoryRepository repository = mock(DeliveryHistoryRepository.class);
    // batchSize, maxAttempts, initialBackoffSeconds, maxBackoffSeconds, leaseSeconds
    private final DeliveryHistoryService service =
        new DeliveryHistoryService(repository, new DeliveryProperties(20, 10, 10, 600, 120));

    // ---------- объяснение причины ----------

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "PENDING | 0 | false | Ожидает отправки",
        "PENDING | 1 | false | Отправляется",
        "PENDING | 3 | true  | Временный сбой, будет повторная попытка",
        "CANCELLED | 1 | false | Канал был выключен или недоступен к моменту отправки",
        "FAILED | 10 | true | Не удалось доставить за 10 попыток",
        "FAILED | 1 | true | Получатель недоступен: канал помечен неисправным. Проверьте его в настройках"
    })
    void explainsWhatHappenedByStatusAndAttempts(String status, int attempts, boolean hasError, String expectedReason) {
        when(repository.findPage(USER_ID, null, null, null, 21)).thenReturn(List.of(row(5, status, attempts, hasError)));

        DeliveryHistoryService.Item item = service.history(USER_ID, null, null, null, 20).items().get(0);

        assertThat(item.reason()).isEqualTo(expectedReason);
    }

    @Test
    void deliveredNotificationNeedsNoExplanation() {
        when(repository.findPage(USER_ID, null, null, null, 21)).thenReturn(List.of(row(5, "SENT", 1, false)));

        assertThat(service.history(USER_ID, null, null, null, 20).items().get(0).reason()).isNull();
    }

    @Test
    void passesTheRecordFieldsThroughWithoutSequenceNumber() {
        Row row = row(7, "SENT", 1, false);
        when(repository.findPage(USER_ID, null, null, null, 21)).thenReturn(List.of(row));

        DeliveryHistoryService.Item item = service.history(USER_ID, null, null, null, 20).items().get(0);

        assertThat(item.id()).isEqualTo(row.id());
        assertThat(item.channelType()).isEqualTo("TELEGRAM");
        assertThat(item.eventType()).isEqualTo("MONITOR_DOWN");
        assertThat(item.targetUrl()).isEqualTo("https://example.com");
        assertThat(item.details()).isEqualTo("ConnectException");
        assertThat(item.status()).isEqualTo("SENT");
        assertThat(item.attempts()).isEqualTo(1);
    }

    // ---------- страницы ----------

    @Test
    void asksForOneRecordMoreToKnowWhetherThereIsANextPage() {
        when(repository.findPage(USER_ID, null, null, null, 3)).thenReturn(List.of());

        service.history(USER_ID, null, null, null, 2);

        verify(repository).findPage(USER_ID, null, null, null, 3);
    }

    @Test
    void fullPageWithMoreBehindItReturnsCursorOfItsLastRecord() {
        when(repository.findPage(USER_ID, null, null, null, 3)).thenReturn(List.of(
            row(30, "SENT", 1, false), row(20, "SENT", 1, false), row(10, "SENT", 1, false)));

        DeliveryHistoryService.Page page = service.history(USER_ID, null, null, null, 2);

        // Третья запись служила только признаком "есть ещё" и в страницу не входит
        assertThat(page.items()).hasSize(2);
        assertThat(page.nextCursor()).isEqualTo(20L);
    }

    @Test
    void lastPageHasNoCursor() {
        when(repository.findPage(USER_ID, null, null, null, 3)).thenReturn(List.of(
            row(20, "SENT", 1, false), row(10, "SENT", 1, false)));

        DeliveryHistoryService.Page page = service.history(USER_ID, null, null, null, 2);

        assertThat(page.items()).hasSize(2);
        assertThat(page.nextCursor()).isNull();
    }

    @Test
    void emptyHistoryIsAnEmptyPage() {
        when(repository.findPage(USER_ID, null, null, null, 21)).thenReturn(List.of());

        DeliveryHistoryService.Page page = service.history(USER_ID, null, null, null, 20);

        assertThat(page.items()).isEmpty();
        assertThat(page.nextCursor()).isNull();
    }

    @Test
    void passesFiltersAndCursorToTheRepository() {
        when(repository.findPage(USER_ID, "FAILED", "EMAIL", 55L, 21)).thenReturn(List.of());

        service.history(USER_ID, "FAILED", "EMAIL", 55L, 20);

        verify(repository).findPage(USER_ID, "FAILED", "EMAIL", 55L, 21);
    }

    private static Row row(long seq, String status, int attempts, boolean hasError) {
        return new Row(seq, UUID.randomUUID(), "TELEGRAM", "MONITOR_DOWN", "https://example.com", "ConnectException",
            Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-01-01T00:00:01Z"), null, status, attempts,
            hasError, Instant.parse("2026-01-01T00:01:00Z"));
    }
}
