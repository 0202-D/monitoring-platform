package com.monitoring.webui.views;

import com.monitoring.webui.client.NotificationApiClient;
import com.monitoring.webui.client.NotificationApiClient.NotificationApiException;
import com.monitoring.webui.testsupport.VaadinTestSupport;
import com.monitoring.webui.views.channels.EmailChannelCard;
import com.monitoring.webui.views.channels.TelegramChannelCard;
import com.vaadin.flow.component.PollEvent;
import com.vaadin.flow.component.ComponentUtil;
import com.vaadin.flow.component.UI;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.monitoring.webui.testsupport.TestData.channel;
import static com.monitoring.webui.testsupport.VaadinTestSupport.badgeText;
import static com.monitoring.webui.testsupport.VaadinTestSupport.findAll;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

class SettingsViewTest {

    private static final int POLL_INTERVAL_MS = 3_000;

    private NotificationApiClient api;

    @BeforeEach
    void setUp() {
        VaadinTestSupport.startVaadin();
        api = mock(NotificationApiClient.class);
    }

    @AfterEach
    void tearDown() {
        VaadinTestSupport.stopVaadin();
    }

    @Test
    void rendersBothCardsFromChannelList() {
        doReturn(List.of(
            channel("TELEGRAM", true, "ACTIVE", null, null),
            channel("EMAIL", true, "PENDING_VERIFICATION", null, "a***@example.com"))).when(api).listChannels();

        SettingsView view = new SettingsView(api);

        assertThat(badgeText(telegramCard(view))).isEqualTo("Включено");
        assertThat(badgeText(emailCard(view))).isEqualTo("Ждёт подтверждения");
    }

    @Test
    void showsNotConnectedForChannelsTheServerKnowsNothingAbout() {
        doReturn(List.of()).when(api).listChannels();

        SettingsView view = new SettingsView(api);

        assertThat(badgeText(telegramCard(view))).isEqualTo("Не подключён");
        assertThat(badgeText(emailCard(view))).isEqualTo("Не подключён");
    }

    @Test
    void showsNoDataWhenServiceIsUnavailable() {
        doThrow(new NotificationApiException("недоступен", null)).when(api).listChannels();

        SettingsView view = new SettingsView(api);

        assertThat(badgeText(telegramCard(view))).isEqualTo("Нет данных");
        assertThat(badgeText(emailCard(view))).isEqualTo("Нет данных");
    }

    // ---------- опрос только пока есть чего ждать ----------

    @Test
    void pollsWhileEmailWaitsForConfirmation() {
        doReturn(List.of(channel("EMAIL", true, "PENDING_VERIFICATION", null, "a***@example.com")))
            .when(api).listChannels();

        UI.getCurrent().add(new SettingsView(api));

        assertThat(UI.getCurrent().getPollInterval()).isEqualTo(POLL_INTERVAL_MS);
    }

    @Test
    void doesNotPollWhenNothingIsWaiting() {
        doReturn(List.of(
            channel("TELEGRAM", true, "ACTIVE", null, null),
            channel("EMAIL", true, "ACTIVE", null, "a***@example.com"))).when(api).listChannels();

        UI.getCurrent().add(new SettingsView(api));

        assertThat(UI.getCurrent().getPollInterval()).isEqualTo(-1);
    }

    @Test
    void pollDetectsConfirmationAndStopsPolling() {
        doReturn(List.of(channel("EMAIL", true, "PENDING_VERIFICATION", null, "a***@example.com")))
            .when(api).listChannels();
        SettingsView view = new SettingsView(api);
        UI.getCurrent().add(view);
        assertThat(UI.getCurrent().getPollInterval()).isEqualTo(POLL_INTERVAL_MS);

        // Адрес подтвердили в другой вкладке
        doReturn(List.of(channel("EMAIL", true, "ACTIVE", null, "a***@example.com"))).when(api).listChannels();
        firePoll();

        assertThat(badgeText(emailCard(view))).isEqualTo("Включено");
        assertThat(UI.getCurrent().getPollInterval()).isEqualTo(-1);
    }

    @Test
    void failedPollKeepsCardsAsTheyWere() {
        // Фоновый опрос не стирает карточки и не засыпает пользователя ошибками: следующий опрос повторит попытку
        doReturn(List.of(channel("EMAIL", true, "PENDING_VERIFICATION", null, "a***@example.com")))
            .when(api).listChannels();
        SettingsView view = new SettingsView(api);
        UI.getCurrent().add(view);

        doThrow(new NotificationApiException("недоступен", null)).when(api).listChannels();
        firePoll();

        assertThat(badgeText(emailCard(view))).isEqualTo("Ждёт подтверждения");
        assertThat(UI.getCurrent().getPollInterval()).isEqualTo(POLL_INTERVAL_MS);
    }

    @Test
    void leavingThePageTurnsPollingOff() {
        doReturn(List.of(channel("EMAIL", true, "PENDING_VERIFICATION", null, "a***@example.com")))
            .when(api).listChannels();
        SettingsView view = new SettingsView(api);
        UI.getCurrent().add(view);

        view.removeFromParent();

        // Интервал опроса относится ко всему UI: иначе он продолжился бы на других страницах
        assertThat(UI.getCurrent().getPollInterval()).isEqualTo(-1);
    }

    private static void firePoll() {
        ComponentUtil.fireEvent(UI.getCurrent(), new PollEvent(UI.getCurrent(), true));
    }

    private static TelegramChannelCard telegramCard(SettingsView view) {
        return findAll(view, TelegramChannelCard.class).get(0);
    }

    private static EmailChannelCard emailCard(SettingsView view) {
        return findAll(view, EmailChannelCard.class).get(0);
    }
}
