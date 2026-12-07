package com.monitoring.webui.views;

import com.monitoring.webui.client.CoreApiClient;
import com.monitoring.webui.client.CoreApiClient.CoreApiException;
import com.monitoring.webui.client.dto.CreateMonitorRequestDto;
import com.monitoring.webui.client.dto.MonitorDto;
import com.monitoring.webui.client.dto.UpdateMonitorRequestDto;
import com.monitoring.webui.testsupport.VaadinTestSupport;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.combobox.ComboBox;
import com.vaadin.flow.component.confirmdialog.ConfirmDialog;
import com.vaadin.flow.component.dialog.Dialog;
import com.vaadin.flow.component.grid.Grid;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.orderedlayout.HorizontalLayout;
import com.vaadin.flow.component.textfield.IntegerField;
import com.vaadin.flow.component.textfield.TextField;
import com.vaadin.flow.data.renderer.ComponentRenderer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import static com.monitoring.webui.testsupport.DialogTestSupport.attach;
import static com.monitoring.webui.testsupport.DialogTestSupport.buttonIn;
import static com.monitoring.webui.testsupport.DialogTestSupport.cancel;
import static com.monitoring.webui.testsupport.DialogTestSupport.click;
import static com.monitoring.webui.testsupport.DialogTestSupport.confirm;
import static com.monitoring.webui.testsupport.DialogTestSupport.inside;
import static com.monitoring.webui.testsupport.DialogTestSupport.loginAs;
import static com.monitoring.webui.testsupport.DialogTestSupport.noneOpen;
import static com.monitoring.webui.testsupport.DialogTestSupport.openDialog;
import static com.monitoring.webui.testsupport.TestData.monitor;
import static com.monitoring.webui.testsupport.VaadinTestSupport.findAll;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** Диалоги создания, изменения и удаления монитора, а также бейджи статусов в таблице. */
class MonitorDialogsTest {

    private static final String TARGET = "URL / хост";
    private static final String INTERVAL = "Интервал проверки (сек)";

    private CoreApiClient api;
    private MonitorsView view;

    @BeforeEach
    void setUp() {
        VaadinTestSupport.startVaadin();
        loginAs("Alice Smith");
        api = mock(CoreApiClient.class);
        view = new MonitorsView(api);
        UI.getCurrent().add(view);
        // Всё, что страница делает при открытии (загрузка списка), в тестах диалогов не интересует
        clearInvocations(api);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        VaadinTestSupport.stopVaadin();
    }

    // ---------- создание ----------

    @Test
    void createDialogOpensWithDefaults() {
        Dialog dialog = openCreateDialog();

        assertThat(dialog.getHeaderTitle()).isEqualTo("Новый монитор");
        assertThat(typeField(dialog).getValue()).isEqualTo("HTTP");
        assertThat(inside(dialog, IntegerField.class, INTERVAL).getValue()).isEqualTo(300);
        assertThat(inside(dialog, TextField.class, TARGET).getHelperText()).contains("http:// или https://");
    }

    @Test
    void createsMonitorFromEnteredValuesAndRefreshesTable() {
        Dialog dialog = openCreateDialog();
        inside(dialog, TextField.class, TARGET).setValue("https://example.com");
        inside(dialog, IntegerField.class, INTERVAL).setValue(120);

        click(buttonIn(dialog, "Создать"));

        verify(api).createMonitor(new CreateMonitorRequestDto("HTTP", "https://example.com", 120));
        verify(api).listMonitors();
        assertThat(dialog.isOpened()).isFalse();
    }

    @Test
    void dnsMonitorKeepsSpacesBetweenPartsOfTheTarget() {
        Dialog dialog = openCreateDialog();
        typeField(dialog).setValue("DNS");
        inside(dialog, TextField.class, TARGET).setValue("example.com MX mail.example.com");

        click(buttonIn(dialog, "Создать"));

        verify(api).createMonitor(new CreateMonitorRequestDto("DNS", "example.com MX mail.example.com", 300));
    }

    @Test
    void changingTypeUpdatesTheHintUnderTheAddressField() {
        Dialog dialog = openCreateDialog();
        TextField target = inside(dialog, TextField.class, TARGET);

        typeField(dialog).setValue("DNS");
        assertThat(target.getHelperText()).contains("тип записи");

        typeField(dialog).setValue("SSL");
        assertThat(target.getHelperText()).contains("порту 443");
    }

    @Test
    void invalidAddressIsRejectedBeforeCallingTheServer() {
        Dialog dialog = openCreateDialog();
        // для HTTP-монитора адрес без http:// недопустим
        inside(dialog, TextField.class, TARGET).setValue("example.com");

        click(buttonIn(dialog, "Создать"));

        verify(api, never()).createMonitor(any());
        assertThat(dialog.isOpened()).isTrue();
    }

    @Test
    void emptyAddressIsRejectedBeforeCallingTheServer() {
        Dialog dialog = openCreateDialog();

        click(buttonIn(dialog, "Создать"));

        verify(api, never()).createMonitor(any());
        assertThat(dialog.isOpened()).isTrue();
    }

    @Test
    void tooShortIntervalIsRejectedBeforeCallingTheServer() {
        Dialog dialog = openCreateDialog();
        inside(dialog, TextField.class, TARGET).setValue("https://example.com");
        inside(dialog, IntegerField.class, INTERVAL).setValue(30);

        click(buttonIn(dialog, "Создать"));

        verify(api, never()).createMonitor(any());
        assertThat(dialog.isOpened()).isTrue();
    }

    @Test
    void serverRefusalKeepsDialogOpenSoTheInputIsNotLost() {
        doThrow(new CoreApiException("Достигнут лимит FREE-плана. Оформите PRO для увеличения лимита.", null))
            .when(api).createMonitor(any());
        Dialog dialog = openCreateDialog();
        inside(dialog, TextField.class, TARGET).setValue("https://example.com");

        click(buttonIn(dialog, "Создать"));

        assertThat(dialog.isOpened()).isTrue();
        assertThat(inside(dialog, TextField.class, TARGET).getValue()).isEqualTo("https://example.com");
        // таблица при неудаче не перечитывается
        verify(api, never()).listMonitors();
    }

    @Test
    void cancelClosesDialogWithoutCallingTheServer() {
        Dialog dialog = openCreateDialog();
        inside(dialog, TextField.class, TARGET).setValue("https://example.com");

        click(buttonIn(dialog, "Отмена"));

        assertThat(dialog.isOpened()).isFalse();
        verify(api, never()).createMonitor(any());
    }

    // ---------- изменение ----------

    @Test
    void editDialogShowsCurrentValues() {
        MonitorDto monitor = monitor("DNS", "example.com MX", "UP");

        Dialog dialog = openEditDialog(monitor);

        assertThat(dialog.getHeaderTitle()).isEqualTo("Редактировать монитор");
        assertThat(inside(dialog, TextField.class, TARGET).getValue()).isEqualTo("example.com MX");
        assertThat(inside(dialog, TextField.class, TARGET).getHelperText()).contains("тип записи");
        assertThat(inside(dialog, IntegerField.class, INTERVAL).getValue()).isEqualTo(300);
        assertThat(inside(dialog, Checkbox.class, "Активен").getValue()).isTrue();
    }

    @Test
    void savesChangedFieldsOfTheSameMonitor() {
        MonitorDto monitor = monitor("HTTP", "https://example.com", "UP");
        Dialog dialog = openEditDialog(monitor);
        inside(dialog, TextField.class, TARGET).setValue("https://example.org");
        inside(dialog, IntegerField.class, INTERVAL).setValue(600);
        inside(dialog, Checkbox.class, "Активен").setValue(false);

        click(buttonIn(dialog, "Сохранить"));

        verify(api).updateMonitor(monitor.id(), new UpdateMonitorRequestDto("https://example.org", 600, false));
        verify(api).listMonitors();
        assertThat(dialog.isOpened()).isFalse();
    }

    @Test
    void invalidAddressInEditDialogIsRejectedUsingTheRulesOfTheMonitorType() {
        MonitorDto monitor = monitor("HTTP", "https://example.com", "UP");
        Dialog dialog = openEditDialog(monitor);
        inside(dialog, TextField.class, TARGET).setValue("not a url");

        click(buttonIn(dialog, "Сохранить"));

        verify(api, never()).updateMonitor(any(), any());
        assertThat(dialog.isOpened()).isTrue();
    }

    @Test
    void tooShortIntervalInEditDialogIsRejected() {
        MonitorDto monitor = monitor("HTTP", "https://example.com", "UP");
        Dialog dialog = openEditDialog(monitor);
        inside(dialog, IntegerField.class, INTERVAL).setValue(10);

        click(buttonIn(dialog, "Сохранить"));

        verify(api, never()).updateMonitor(any(), any());
    }

    @Test
    void monitorDeletedInAnotherTabKeepsEditDialogOpenWithAnExplanation() {
        MonitorDto monitor = monitor("HTTP", "https://example.com", "UP");
        doThrow(new CoreApiException("Монитор не найден или уже удалён", null))
            .when(api).updateMonitor(any(), any());
        Dialog dialog = openEditDialog(monitor);

        click(buttonIn(dialog, "Сохранить"));

        assertThat(dialog.isOpened()).isTrue();
        verify(api, never()).listMonitors();
    }

    // ---------- удаление ----------

    @Test
    void deleteRequiresConfirmationAndThenDeletesTheMonitor() {
        MonitorDto monitor = monitor("HTTP", "https://example.com", "UP");
        HorizontalLayout actions = attach(rowActions(monitor));

        click(buttonIn(actions, "Удалить"));

        // Один клик по "Удалить" ничего не удаляет: сначала окно подтверждения
        ConfirmDialog confirmation = openDialog(ConfirmDialog.class);
        verify(api, never()).deleteMonitor(any());

        confirm(confirmation);

        verify(api).deleteMonitor(monitor.id());
        verify(api).listMonitors();
    }

    @Test
    void cancellingDeletionKeepsTheMonitor() {
        MonitorDto monitor = monitor("HTTP", "https://example.com", "UP");
        HorizontalLayout actions = attach(rowActions(monitor));
        click(buttonIn(actions, "Удалить"));

        cancel(openDialog(ConfirmDialog.class));

        verify(api, never()).deleteMonitor(any());
        verify(api, never()).listMonitors();
    }

    @Test
    void failedDeletionDoesNotRefreshTheTable() {
        MonitorDto monitor = monitor("HTTP", "https://example.com", "UP");
        doThrow(new CoreApiException("core-api недоступен", null)).when(api).deleteMonitor(monitor.id());
        HorizontalLayout actions = attach(rowActions(monitor));
        click(buttonIn(actions, "Удалить"));

        confirm(openDialog(ConfirmDialog.class));

        verify(api, never()).listMonitors();
    }

    @Test
    void noDialogIsOpenUntilTheUserAsksForOne() {
        assertThat(noneOpen(Dialog.class)).isTrue();
        assertThat(noneOpen(ConfirmDialog.class)).isTrue();
    }

    // ---------- бейджи статусов в таблице ----------

    @Test
    void statusBadgesUseTheRightColourForEachStatus() {
        assertThat(badgeThemes("UP")).contains("badge", "success");
        assertThat(badgeThemes("DOWN")).contains("badge", "error");
        // "сертификат скоро истекает": жёлтый, а не красный: сайт при этом работает
        assertThat(badgeThemes("WARNING")).contains("badge", "warning");
        assertThat(badgeThemes("UNKNOWN")).contains("badge", "contrast");
    }

    @Test
    void statusBadgeShowsTheStatusText() {
        assertThat(statusBadge("WARNING").getText()).isEqualTo("WARNING");
    }

    // ---------- вспомогательные методы ----------

    private Dialog openCreateDialog() {
        click(buttonIn(view, "Добавить монитор"));
        return openDialog(Dialog.class);
    }

    private Dialog openEditDialog(MonitorDto monitor) {
        HorizontalLayout actions = attach(rowActions(monitor));
        click(buttonIn(actions, "Изменить"));
        return openDialog(Dialog.class);
    }

    @SuppressWarnings("unchecked")
    private ComboBox<String> typeField(Dialog dialog) {
        return (ComboBox<String>) inside(dialog, ComboBox.class, "Тип");
    }

    /** Кнопки "Изменить" и "Удалить" строки таблицы: компонент, который таблица строит для этого монитора. */
    @SuppressWarnings("unchecked")
    private HorizontalLayout rowActions(MonitorDto monitor) {
        Grid<MonitorDto> grid = (Grid<MonitorDto>) findAll(view, Grid.class).get(0);
        // колонки: тип, адрес, интервал, статус, следующая проверка, действия
        ComponentRenderer<HorizontalLayout, MonitorDto> renderer =
            (ComponentRenderer<HorizontalLayout, MonitorDto>) grid.getColumns().get(5).getRenderer();
        return renderer.createComponent(monitor);
    }

    @SuppressWarnings("unchecked")
    private Span statusBadge(String status) {
        Grid<MonitorDto> grid = (Grid<MonitorDto>) findAll(view, Grid.class).get(0);
        ComponentRenderer<Span, MonitorDto> renderer =
            (ComponentRenderer<Span, MonitorDto>) grid.getColumns().get(3).getRenderer();
        return renderer.createComponent(monitor("HTTP", "https://example.com", status));
    }

    private java.util.Set<String> badgeThemes(String status) {
        Component badge = statusBadge(status);
        return new java.util.HashSet<>(badge.getElement().getThemeList());
    }
}
