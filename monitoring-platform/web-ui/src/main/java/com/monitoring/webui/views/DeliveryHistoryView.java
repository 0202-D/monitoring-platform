package com.monitoring.webui.views;

import com.monitoring.webui.client.NotificationApiClient;
import com.monitoring.webui.client.NotificationApiClient.NotificationApiException;
import com.monitoring.webui.client.dto.DeliveryHistoryItemDto;
import com.monitoring.webui.client.dto.DeliveryHistoryPageDto;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.grid.Grid;
import com.vaadin.flow.component.html.H2;
import com.vaadin.flow.component.html.Paragraph;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.notification.Notification;
import com.vaadin.flow.component.notification.NotificationVariant;
import com.vaadin.flow.component.orderedlayout.FlexComponent;
import com.vaadin.flow.component.orderedlayout.HorizontalLayout;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.data.renderer.ComponentRenderer;
import com.vaadin.flow.router.PageTitle;
import com.vaadin.flow.router.Route;
import jakarta.annotation.security.PermitAll;

import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * История уведомлений: что и когда было отправлено, в какой канал и чем закончилось. Записи хранятся
 * ограниченное время, старые удаляются автоматически. Страницы подгружаются кнопкой "Показать ещё":
 * сервер отдаёт курсор следующей страницы.
 */
@Route(value = "history", layout = MainLayout.class)
@PageTitle("История уведомлений — Monitoring Platform")
@PermitAll
public class DeliveryHistoryView extends VerticalLayout {

    static final int PAGE_SIZE = 20;

    private static final String ALL = "ALL";
    private static final String DEFAULT_EMPTY_TEXT = "Уведомлений пока нет: они появятся, когда монитор сменит статус.";
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss");

    private final NotificationApiClient notificationApi;
    private final Grid<DeliveryHistoryItemDto> grid = new Grid<>();
    private final List<DeliveryHistoryItemDto> loaded = new ArrayList<>();
    private final Select<String> statusFilter = new Select<>();
    private final Select<String> channelFilter = new Select<>();
    private final Button loadMoreButton = new Button("Показать ещё");
    private final Paragraph emptyText = new Paragraph(DEFAULT_EMPTY_TEXT);

    // До ответа браузера время показывается в UTC; потом обновляется в поясе пользователя
    private ZoneId browserZone = ZoneOffset.UTC;
    private Long nextCursor;
    private boolean lastLoadFailed;

    public DeliveryHistoryView(NotificationApiClient notificationApi) {
        this.notificationApi = notificationApi;

        setPadding(true);

        configureFilters();
        configureGrid();
        loadMoreButton.addClickListener(e -> loadPage());

        Button refreshButton = new Button("Обновить", e -> reload());
        HorizontalLayout filters = new HorizontalLayout(statusFilter, channelFilter, refreshButton);
        filters.setAlignItems(Alignment.END);

        add(new H2("История уведомлений"), filters, emptyText, grid, loadMoreButton);

        UI.getCurrent().getPage()
            .executeJs("return Intl.DateTimeFormat().resolvedOptions().timeZone")
            .then(String.class, timezone -> {
                browserZone = ZoneId.of(timezone);
                grid.getDataProvider().refreshAll();
            });

        reload();
    }

    private void configureFilters() {
        statusFilter.setLabel("Статус");
        statusFilter.setItems(ALL, "SENT", "FAILED", "PENDING", "CANCELLED");
        statusFilter.setItemLabelGenerator(DeliveryHistoryView::statusFilterLabel);
        statusFilter.setValue(ALL);
        // Слушатели добавляются после начальных значений, иначе установка ALL запустила бы лишнюю загрузку
        statusFilter.addValueChangeListener(e -> reload());

        channelFilter.setLabel("Канал");
        channelFilter.setItems(ALL, "TELEGRAM", "EMAIL");
        channelFilter.setItemLabelGenerator(value -> ALL.equals(value) ? "Все" : channelLabel(value));
        channelFilter.setValue(ALL);
        channelFilter.addValueChangeListener(e -> reload());
    }

    private void configureGrid() {
        grid.addColumn(item -> formatTime(item)).setHeader("Время").setAutoWidth(true);
        grid.addColumn(item -> eventText(item.eventType(), item.details()))
            .setHeader("Событие").setAutoWidth(true).setFlexGrow(1);
        grid.addColumn(DeliveryHistoryItemDto::targetUrl).setHeader("Монитор").setAutoWidth(true);
        grid.addColumn(item -> channelLabel(item.channelType())).setHeader("Канал").setAutoWidth(true);
        grid.addColumn(new ComponentRenderer<>(this::statusBadge)).setHeader("Статус").setAutoWidth(true);
        grid.addColumn(DeliveryHistoryItemDto::attempts).setHeader("Попыток").setAutoWidth(true);
        grid.addColumn(item -> item.reason() == null ? "—" : item.reason())
            .setHeader("Подробности").setAutoWidth(true).setFlexGrow(1);
        // Страница прокручивается целиком, а не только таблица: так удобнее с кнопкой "Показать ещё" под ней
        grid.setAllRowsVisible(true);
    }

    /** Заново с первой страницы: смена фильтра или кнопка "Обновить". */
    private void reload() {
        loaded.clear();
        nextCursor = null;
        loadPage();
    }

    private void loadPage() {
        try {
            DeliveryHistoryPageDto page = notificationApi.listDeliveries(
                selected(statusFilter), selected(channelFilter), nextCursor, PAGE_SIZE);
            loaded.addAll(page.items());
            nextCursor = page.nextCursor();
            lastLoadFailed = false;
        } catch (NotificationApiException e) {
            // Уже показанные записи остаются: сбой подгрузки не должен стирать то, что человек читает
            lastLoadFailed = true;
            showError(e.getMessage());
        }
        render();
    }

    private void render() {
        grid.setItems(new ArrayList<>(loaded));
        boolean empty = loaded.isEmpty();
        emptyText.setText(empty && lastLoadFailed
            ? "Не удалось загрузить историю уведомлений. Нажмите «Обновить»."
            : DEFAULT_EMPTY_TEXT);
        emptyText.setVisible(empty);
        grid.setVisible(!empty);
        loadMoreButton.setVisible(nextCursor != null);
    }

    private static String selected(Select<String> filter) {
        return ALL.equals(filter.getValue()) ? null : filter.getValue();
    }

    private String formatTime(DeliveryHistoryItemDto item) {
        return item.occurredAt() == null ? "—" : item.occurredAt().atZone(browserZone).format(TIME_FORMAT);
    }

    private Span statusBadge(DeliveryHistoryItemDto item) {
        Span badge = new Span(statusLabel(item.status()));
        badge.getElement().getThemeList().add("badge");
        switch (item.status() == null ? "" : item.status()) {
            case "SENT" -> badge.getElement().getThemeList().add("success");
            case "FAILED" -> badge.getElement().getThemeList().add("error");
            case "PENDING" -> badge.getElement().getThemeList().add("warning");
            default -> badge.getElement().getThemeList().add("contrast");
        }
        return badge;
    }

    private void showError(String message) {
        Notification notification = Notification.show(message, 4000, Notification.Position.MIDDLE);
        notification.addThemeVariants(NotificationVariant.LUMO_ERROR);
    }

    // ---------- подписи ----------

    static String eventText(String type, String details) {
        String base = switch (type == null ? "" : type) {
            case "MONITOR_DOWN" -> "Монитор недоступен";
            case "MONITOR_UP" -> "Монитор снова доступен";
            case "SSL_EXPIRING" -> "Сертификат скоро истекает";
            case "SSL_RENEWED" -> "Сертификат продлён";
            // Новый тип события, о котором интерфейс ещё не знает: показываем как есть, а не прячем запись
            default -> type == null || type.isBlank() ? "Событие" : type;
        };
        return details == null || details.isBlank() ? base : base + ": " + details;
    }

    static String channelLabel(String channel) {
        return switch (channel == null ? "" : channel) {
            case "TELEGRAM" -> "Telegram";
            case "EMAIL" -> "Email";
            default -> channel == null ? "—" : channel;
        };
    }

    static String statusLabel(String status) {
        return switch (status == null ? "" : status) {
            case "SENT" -> "Доставлено";
            case "FAILED" -> "Не доставлено";
            case "PENDING" -> "В очереди";
            case "CANCELLED" -> "Отменено";
            default -> status == null ? "—" : status;
        };
    }

    private static String statusFilterLabel(String value) {
        return ALL.equals(value) ? "Все" : statusLabel(value);
    }
}
