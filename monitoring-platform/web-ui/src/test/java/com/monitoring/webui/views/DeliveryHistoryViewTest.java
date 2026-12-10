package com.monitoring.webui.views;

import com.monitoring.webui.client.NotificationApiClient;
import com.monitoring.webui.client.NotificationApiClient.NotificationApiException;
import com.monitoring.webui.client.dto.DeliveryHistoryItemDto;
import com.monitoring.webui.client.dto.DeliveryHistoryPageDto;
import com.monitoring.webui.testsupport.VaadinTestSupport;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.grid.Grid;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.data.renderer.ComponentRenderer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static com.monitoring.webui.testsupport.VaadinTestSupport.button;
import static com.monitoring.webui.testsupport.VaadinTestSupport.click;
import static com.monitoring.webui.testsupport.VaadinTestSupport.containsText;
import static com.monitoring.webui.testsupport.VaadinTestSupport.field;
import static com.monitoring.webui.testsupport.VaadinTestSupport.findAll;
import static com.monitoring.webui.testsupport.VaadinTestSupport.shownButtonTexts;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DeliveryHistoryViewTest {

    private static final int PAGE_SIZE = 20;
    private static final int STATUS_COLUMN = 4;

    private NotificationApiClient api;

    @BeforeEach
    void setUp() {
        VaadinTestSupport.startVaadin();
        api = mock(NotificationApiClient.class);
        when(api.listDeliveries(any(), any(), any(), anyInt())).thenReturn(new DeliveryHistoryPageDto(List.of(), null));
    }

    @AfterEach
    void tearDown() {
        VaadinTestSupport.stopVaadin();
    }

    // ---------- загрузка ----------

    @Test
    void loadsTheFirstPageWithoutFiltersOnOpening() {
        when(api.listDeliveries(null, null, null, PAGE_SIZE)).thenReturn(page(null, item("SENT"), item("FAILED")));

        DeliveryHistoryView view = new DeliveryHistoryView(api);

        verify(api).listDeliveries(null, null, null, PAGE_SIZE);
        assertThat(items(view)).hasSize(2);
    }

    @Test
    void showsAHintInsteadOfAnEmptyTable() {
        DeliveryHistoryView view = new DeliveryHistoryView(api);

        assertThat(containsText(view, "Уведомлений пока нет")).isTrue();
        assertThat(grid(view).isVisible()).isFalse();
    }

    @Test
    void hidesTheHintWhenThereAreRecords() {
        when(api.listDeliveries(null, null, null, PAGE_SIZE)).thenReturn(page(null, item("SENT")));

        DeliveryHistoryView view = new DeliveryHistoryView(api);

        assertThat(containsText(view, "Уведомлений пока нет")).isFalse();
        assertThat(grid(view).isVisible()).isTrue();
    }

    @Test
    void failedFirstLoadSaysSoInsteadOfClaimingThereIsNothing() {
        when(api.listDeliveries(any(), any(), any(), anyInt())).thenThrow(new NotificationApiException("недоступен", null));

        DeliveryHistoryView view = new DeliveryHistoryView(api);

        assertThat(containsText(view, "Не удалось загрузить историю уведомлений")).isTrue();
        assertThat(containsText(view, "Уведомлений пока нет")).isFalse();
    }

    // ---------- "Показать ещё" ----------

    @Test
    void offersToLoadMoreOnlyWhenTheServerHasAnotherPage() {
        when(api.listDeliveries(null, null, null, PAGE_SIZE)).thenReturn(page(42L, item("SENT")));
        assertThat(shownButtonTexts(new DeliveryHistoryView(api))).contains("Показать ещё");

        when(api.listDeliveries(null, null, null, PAGE_SIZE)).thenReturn(page(null, item("SENT")));
        assertThat(shownButtonTexts(new DeliveryHistoryView(api))).doesNotContain("Показать ещё");
    }

    @Test
    void loadMoreAsksForTheNextPageByCursorAndAppends() {
        when(api.listDeliveries(null, null, null, PAGE_SIZE)).thenReturn(page(42L, item("SENT"), item("SENT")));
        when(api.listDeliveries(null, null, 42L, PAGE_SIZE)).thenReturn(page(null, item("FAILED")));
        DeliveryHistoryView view = new DeliveryHistoryView(api);

        click(button(view, "Показать ещё"));

        verify(api).listDeliveries(null, null, 42L, PAGE_SIZE);
        assertThat(items(view)).hasSize(3);
        assertThat(shownButtonTexts(view)).doesNotContain("Показать ещё");
    }

    @Test
    void failedLoadMoreKeepsWhatIsAlreadyShown() {
        when(api.listDeliveries(null, null, null, PAGE_SIZE)).thenReturn(page(42L, item("SENT"), item("SENT")));
        when(api.listDeliveries(null, null, 42L, PAGE_SIZE)).thenThrow(new NotificationApiException("недоступен", null));
        DeliveryHistoryView view = new DeliveryHistoryView(api);

        click(button(view, "Показать ещё"));

        assertThat(items(view)).hasSize(2);
        // человек может нажать ещё раз
        assertThat(shownButtonTexts(view)).contains("Показать ещё");
    }

    // ---------- фильтры и обновление ----------

    @Test
    void statusFilterReloadsFromTheBeginningWithTheChosenStatus() {
        when(api.listDeliveries(null, null, null, PAGE_SIZE)).thenReturn(page(42L, item("SENT"), item("SENT")));
        when(api.listDeliveries("FAILED", null, null, PAGE_SIZE)).thenReturn(page(null, item("FAILED")));
        DeliveryHistoryView view = new DeliveryHistoryView(api);

        statusFilter(view).setValue("FAILED");

        verify(api).listDeliveries("FAILED", null, null, PAGE_SIZE);
        // прежние записи заменены, а не дополнены
        assertThat(items(view)).hasSize(1);
    }

    @Test
    void channelAndStatusFiltersCombine() {
        DeliveryHistoryView view = new DeliveryHistoryView(api);

        statusFilter(view).setValue("FAILED");
        channelFilter(view).setValue("EMAIL");

        verify(api).listDeliveries("FAILED", "EMAIL", null, PAGE_SIZE);
    }

    @Test
    void choosingAllRemovesTheFilter() {
        DeliveryHistoryView view = new DeliveryHistoryView(api);
        statusFilter(view).setValue("FAILED");
        clearInvocations(api);

        statusFilter(view).setValue("ALL");

        verify(api).listDeliveries(null, null, null, PAGE_SIZE);
    }

    @Test
    void refreshStartsOverInsteadOfDuplicatingRecords() {
        when(api.listDeliveries(null, null, null, PAGE_SIZE)).thenReturn(page(42L, item("SENT"), item("SENT")));
        DeliveryHistoryView view = new DeliveryHistoryView(api);

        click(button(view, "Обновить"));

        assertThat(items(view)).hasSize(2);
    }

    @Test
    void filtersAreLabelledInRussian() {
        DeliveryHistoryView view = new DeliveryHistoryView(api);

        assertThat(statusFilter(view).getLabel()).isEqualTo("Статус");
        assertThat(channelFilter(view).getLabel()).isEqualTo("Канал");
    }

    // ---------- бейдж статуса ----------

    @Test
    void statusBadgeColourFollowsTheOutcome() {
        DeliveryHistoryView view = new DeliveryHistoryView(api);

        assertThat(badgeThemes(view, "SENT")).contains("badge", "success");
        assertThat(badgeThemes(view, "FAILED")).contains("badge", "error");
        assertThat(badgeThemes(view, "PENDING")).contains("badge", "warning");
        assertThat(badgeThemes(view, "CANCELLED")).contains("badge", "contrast");
    }

    @Test
    void statusBadgeShowsAHumanLabel() {
        DeliveryHistoryView view = new DeliveryHistoryView(api);

        assertThat(statusBadge(view, "SENT").getText()).isEqualTo("Доставлено");
        assertThat(statusBadge(view, "FAILED").getText()).isEqualTo("Не доставлено");
    }

    // ---------- подписи ----------

    @Test
    void describesEveryKindOfEvent() {
        assertThat(DeliveryHistoryView.eventText("MONITOR_DOWN", "ConnectException"))
            .isEqualTo("Монитор недоступен: ConnectException");
        assertThat(DeliveryHistoryView.eventText("MONITOR_UP", null)).isEqualTo("Монитор снова доступен");
        assertThat(DeliveryHistoryView.eventText("SSL_EXPIRING", "осталось дней: 9"))
            .isEqualTo("Сертификат скоро истекает: осталось дней: 9");
        assertThat(DeliveryHistoryView.eventText("SSL_RENEWED", "  ")).isEqualTo("Сертификат продлён");
    }

    @Test
    void anUnknownKindOfEventIsShownAsIsInsteadOfHidingTheRecord() {
        assertThat(DeliveryHistoryView.eventText("MONITOR_PAUSED", null)).isEqualTo("MONITOR_PAUSED");
        assertThat(DeliveryHistoryView.eventText(null, null)).isEqualTo("Событие");
    }

    @Test
    void namesChannelsAndStatuses() {
        assertThat(DeliveryHistoryView.channelLabel("TELEGRAM")).isEqualTo("Telegram");
        assertThat(DeliveryHistoryView.channelLabel("EMAIL")).isEqualTo("Email");
        assertThat(DeliveryHistoryView.channelLabel("SMS")).isEqualTo("SMS");
        assertThat(DeliveryHistoryView.statusLabel("PENDING")).isEqualTo("В очереди");
        assertThat(DeliveryHistoryView.statusLabel("CANCELLED")).isEqualTo("Отменено");
        assertThat(DeliveryHistoryView.statusLabel("UNKNOWN_STATUS")).isEqualTo("UNKNOWN_STATUS");
    }

    // ---------- вспомогательные методы ----------

    private static DeliveryHistoryPageDto page(Long nextCursor, DeliveryHistoryItemDto... items) {
        return new DeliveryHistoryPageDto(List.of(items), nextCursor);
    }

    private static DeliveryHistoryItemDto item(String status) {
        return new DeliveryHistoryItemDto(UUID.randomUUID(), "TELEGRAM", "MONITOR_DOWN", "https://example.com",
            "ConnectException", Instant.parse("2026-01-01T10:00:00Z"), Instant.parse("2026-01-01T10:00:01Z"),
            null, status, 1, Instant.parse("2026-01-01T10:00:01Z"), null);
    }

    @SuppressWarnings("unchecked")
    private static Grid<DeliveryHistoryItemDto> grid(Component view) {
        return (Grid<DeliveryHistoryItemDto>) findAll(view, Grid.class).get(0);
    }

    private static List<DeliveryHistoryItemDto> items(Component view) {
        return grid(view).getGenericDataView().getItems().toList();
    }

    @SuppressWarnings("unchecked")
    private static Select<String> statusFilter(Component view) {
        return (Select<String>) field(view, Select.class, "Статус");
    }

    @SuppressWarnings("unchecked")
    private static Select<String> channelFilter(Component view) {
        return (Select<String>) field(view, Select.class, "Канал");
    }

    @SuppressWarnings("unchecked")
    private static Span statusBadge(Component view, String status) {
        ComponentRenderer<Span, DeliveryHistoryItemDto> renderer =
            (ComponentRenderer<Span, DeliveryHistoryItemDto>) grid(view).getColumns().get(STATUS_COLUMN).getRenderer();
        return renderer.createComponent(item(status));
    }

    private static Set<String> badgeThemes(Component view, String status) {
        return new HashSet<>(statusBadge(view, status).getElement().getThemeList());
    }
}
