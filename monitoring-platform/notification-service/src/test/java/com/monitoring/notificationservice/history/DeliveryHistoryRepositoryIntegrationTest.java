package com.monitoring.notificationservice.history;

import com.monitoring.notificationservice.delivery.DeliveryRepository;
import com.monitoring.notificationservice.delivery.DeliveryRepository.NewDelivery;
import com.monitoring.notificationservice.history.DeliveryHistoryRepository.Row;
import com.monitoring.notificationservice.support.AbstractPostgresIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class DeliveryHistoryRepositoryIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final UUID USER = UUID.fromString("e754da5a-9fb3-47e2-b1f3-68d6163ecc45");
    private static final UUID OTHER_USER = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");

    @Autowired
    private DeliveryRepository deliveries;

    private DeliveryHistoryRepository history;

    @BeforeEach
    void setUp() {
        history = new DeliveryHistoryRepository(jdbc);
    }

    @Test
    void returnsOnlyTheUsersOwnRecords() {
        add("mine-1", USER, "TELEGRAM", "SENT");
        add("theirs", OTHER_USER, "TELEGRAM", "SENT");
        add("mine-2", USER, "EMAIL", "SENT");

        assertThat(eventIds(history.findPage(USER, null, null, null, 50))).containsExactly("mine-2", "mine-1");
        assertThat(history.findPage(UUID.randomUUID(), null, null, null, 50)).isEmpty();
    }

    @Test
    void newestComeFirst() {
        add("e1", USER, "TELEGRAM", "SENT");
        add("e2", USER, "TELEGRAM", "SENT");
        add("e3", USER, "TELEGRAM", "SENT");

        assertThat(eventIds(history.findPage(USER, null, null, null, 50))).containsExactly("e3", "e2", "e1");
    }

    @Test
    void cursorWalksThroughAllRecordsWithoutDuplicatesOrGaps() {
        for (int i = 1; i <= 5; i++) {
            add("e" + i, USER, "TELEGRAM", "SENT");
        }

        List<String> seen = new ArrayList<>();
        Long cursor = null;
        int pages = 0;
        while (true) {
            List<Row> page = history.findPage(USER, null, null, cursor, 2);
            if (page.isEmpty()) {
                break;
            }
            seen.addAll(eventIds(page));
            cursor = page.get(page.size() - 1).seq();
            pages++;
        }

        assertThat(seen).containsExactly("e5", "e4", "e3", "e2", "e1");
        assertThat(pages).isEqualTo(3);
    }

    @Test
    void newRecordsDoNotShiftAlreadyShownPages() {
        // Со смещением (OFFSET) вставка новой записи между запросами двинула бы страницы и дала дубль
        add("e1", USER, "TELEGRAM", "SENT");
        add("e2", USER, "TELEGRAM", "SENT");
        add("e3", USER, "TELEGRAM", "SENT");
        List<Row> first = history.findPage(USER, null, null, null, 2);

        add("e4", USER, "TELEGRAM", "SENT");
        List<Row> second = history.findPage(USER, null, null, first.get(first.size() - 1).seq(), 2);

        assertThat(eventIds(first)).containsExactly("e3", "e2");
        assertThat(eventIds(second)).containsExactly("e1");
    }

    @Test
    void filtersByStatus() {
        add("sent", USER, "TELEGRAM", "SENT");
        add("failed", USER, "TELEGRAM", "FAILED");
        add("pending", USER, "TELEGRAM", "PENDING");

        assertThat(eventIds(history.findPage(USER, "FAILED", null, null, 50))).containsExactly("failed");
    }

    @Test
    void filtersByChannel() {
        add("tg", USER, "TELEGRAM", "SENT");
        add("mail", USER, "EMAIL", "SENT");

        assertThat(eventIds(history.findPage(USER, null, "EMAIL", null, 50))).containsExactly("mail");
    }

    @Test
    void filtersCombineWithEachOtherAndWithTheCursor() {
        add("tg-sent", USER, "TELEGRAM", "SENT");
        add("mail-failed-old", USER, "EMAIL", "FAILED");
        add("mail-failed-new", USER, "EMAIL", "FAILED");
        long newestSeq = history.findPage(USER, "FAILED", "EMAIL", null, 50).get(0).seq();

        assertThat(eventIds(history.findPage(USER, "FAILED", "EMAIL", null, 50)))
            .containsExactly("mail-failed-new", "mail-failed-old");
        assertThat(eventIds(history.findPage(USER, "FAILED", "EMAIL", newestSeq, 50)))
            .containsExactly("mail-failed-old");
    }

    @Test
    void respectsTheLimit() {
        for (int i = 1; i <= 5; i++) {
            add("e" + i, USER, "TELEGRAM", "SENT");
        }

        assertThat(history.findPage(USER, null, null, null, 3)).hasSize(3);
    }

    @Test
    void reportsThatAnErrorHappenedWithoutRevealingItsText() {
        add("with-error", USER, "TELEGRAM", "PENDING");
        jdbc.update("UPDATE notification_delivery SET last_error = 'Could not connect to SMTP host: localhost, port: 1025' "
            + "WHERE event_id = 'with-error'");
        add("clean", USER, "TELEGRAM", "PENDING");

        List<Row> rows = history.findPage(USER, null, null, null, 50);

        assertThat(rows).filteredOn(row -> row.targetUrl().endsWith("with-error")).singleElement()
            .satisfies(row -> assertThat(row.hasError()).isTrue());
        assertThat(rows).filteredOn(row -> row.targetUrl().endsWith("clean")).singleElement()
            .satisfies(row -> assertThat(row.hasError()).isFalse());
    }

    @Test
    void mapsEveryColumnTheHistoryNeeds() {
        add("one", USER, "EMAIL", "SENT");
        jdbc.update("UPDATE notification_delivery SET attempts = 2 WHERE event_id = 'one'");

        Row row = history.findPage(USER, null, null, null, 1).get(0);

        assertThat(row.channelType()).isEqualTo("EMAIL");
        assertThat(row.eventType()).isEqualTo("MONITOR_DOWN");
        assertThat(row.targetUrl()).isEqualTo("https://example.com/one");
        assertThat(row.details()).isEqualTo("boom");
        assertThat(row.status()).isEqualTo("SENT");
        assertThat(row.attempts()).isEqualTo(2);
        assertThat(row.occurredAt()).isEqualTo(Instant.parse("2026-01-01T00:00:00Z"));
        assertThat(row.finishedAt()).isNotNull();
        assertThat(row.nextAttemptAt()).isNotNull();
    }

    // ---------- вспомогательные методы ----------

    private void add(String eventId, UUID user, String channel, String status) {
        deliveries.insertIfAbsent(new NewDelivery(eventId, channel, user, "monitor-" + eventId, "MONITOR_DOWN",
            "https://example.com/" + eventId, "boom", Instant.parse("2026-01-01T00:00:00Z"), null));
        if (!"PENDING".equals(status)) {
            jdbc.update("UPDATE notification_delivery SET status = ?, finished_at = now() "
                + "WHERE event_id = ? AND channel_type = ?", status, eventId, channel);
        }
    }

    private static List<String> eventIds(List<Row> rows) {
        return rows.stream().map(row -> row.targetUrl().substring("https://example.com/".length())).toList();
    }
}
