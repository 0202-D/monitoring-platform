package com.monitoring.webui.views.channels;

import com.monitoring.webui.client.NotificationApiClient.NotificationApiException;
import com.monitoring.webui.client.dto.TelegramLinkDto;
import com.monitoring.webui.testsupport.RecordingHost;
import com.monitoring.webui.testsupport.VaadinTestSupport;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.html.Anchor;
import com.vaadin.flow.component.html.Paragraph;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static com.monitoring.webui.testsupport.TestData.channel;
import static com.monitoring.webui.testsupport.VaadinTestSupport.badgeText;
import static com.monitoring.webui.testsupport.VaadinTestSupport.button;
import static com.monitoring.webui.testsupport.VaadinTestSupport.click;
import static com.monitoring.webui.testsupport.VaadinTestSupport.findAll;
import static com.monitoring.webui.testsupport.VaadinTestSupport.isShown;
import static com.monitoring.webui.testsupport.VaadinTestSupport.shownButtonTexts;
import static com.monitoring.webui.testsupport.VaadinTestSupport.userTogglesCheckbox;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TelegramChannelCardTest {

    private RecordingHost host;
    private TelegramChannelCard card;

    @BeforeEach
    void setUp() {
        VaadinTestSupport.startVaadin();
        host = new RecordingHost();
        card = new TelegramChannelCard(host);
    }

    @AfterEach
    void tearDown() {
        VaadinTestSupport.stopVaadin();
    }

    // ---------- четыре состояния карточки ----------

    @Test
    void notConnectedOffersOnlyConnect() {
        card.render(null);

        assertThat(badgeText(card)).isEqualTo("Не подключён");
        assertThat(shownButtonTexts(card)).containsExactly("Подключить Telegram");
        assertThat(isShown(toggle())).isFalse();
    }

    @Test
    void enabledShowsSwitchOnAndDisconnect() {
        card.render(channel("TELEGRAM", true, "ACTIVE", null, null));

        assertThat(badgeText(card)).isEqualTo("Включено");
        assertThat(shownButtonTexts(card)).containsExactly("Отвязать");
        assertThat(isShown(toggle())).isTrue();
        assertThat(toggle().getValue()).isTrue();
    }

    @Test
    void pausedByUserShowsSwitchOff() {
        card.render(channel("TELEGRAM", false, "ACTIVE", null, null));

        assertThat(badgeText(card)).isEqualTo("Выключено");
        assertThat(toggle().getValue()).isFalse();
        assertThat(statusText()).contains("Вы выключили уведомления");
    }

    @Test
    void brokenChannelShowsReasonAndReconnectInsteadOfSwitch() {
        // Состояние системы важнее выбора пользователя: сломанный канал не работает при любом положении переключателя
        card.render(channel("TELEGRAM", true, "BROKEN", "Бот заблокирован", null));

        assertThat(badgeText(card)).isEqualTo("Требует внимания");
        assertThat(statusText()).contains("Бот заблокирован").contains("Подключите Telegram заново");
        assertThat(shownButtonTexts(card)).containsExactly("Подключить заново", "Отвязать");
        assertThat(isShown(toggle())).isFalse();
    }

    // ---------- привязка по ссылке ----------

    @Test
    void connectShowsLinkAndStartsWaiting() {
        when(host.api.createTelegramLink())
            .thenReturn(new TelegramLinkDto("https://t.me/test_bot?start=abc", Instant.now().plusSeconds(600)));
        card.render(null);

        click(button(card, "Подключить Telegram"));

        assertThat(card.isWaiting()).isTrue();
        assertThat(host.refreshCount).isEqualTo(1);
        Anchor link = findAll(card, Anchor.class).get(0);
        assertThat(link.getHref()).isEqualTo("https://t.me/test_bot?start=abc");
        assertThat(isShown(link)).isTrue();
    }

    @Test
    void connectFailureShowsErrorAndDoesNotWait() {
        when(host.api.createTelegramLink()).thenThrow(new NotificationApiException("Сервис недоступен", null));
        card.render(null);

        click(button(card, "Подключить Telegram"));

        assertThat(host.errors).containsExactly("Сервис недоступен");
        assertThat(card.isWaiting()).isFalse();
        assertThat(host.refreshCount).isZero();
    }

    @Test
    void successfulLinkingEndsWaitingAndHidesLink() {
        when(host.api.createTelegramLink())
            .thenReturn(new TelegramLinkDto("https://t.me/test_bot?start=abc", Instant.now().plusSeconds(600)));
        card.render(null);
        click(button(card, "Подключить Telegram"));

        // Пользователь нажал Start в боте: сервер теперь отдаёт включённый канал
        card.render(channel("TELEGRAM", true, "ACTIVE", null, null));

        assertThat(host.successes).containsExactly("Telegram подключён");
        assertThat(card.isWaiting()).isFalse();
        assertThat(isShown(findAll(card, Anchor.class).get(0))).isFalse();
    }

    @Test
    void expiredLinkEndsWaitingWithError() {
        when(host.api.createTelegramLink())
            .thenReturn(new TelegramLinkDto("https://t.me/test_bot?start=abc", Instant.now().minusSeconds(1)));
        card.render(null);
        click(button(card, "Подключить Telegram"));

        card.render(null);

        assertThat(host.errors).containsExactly("Срок действия ссылки истёк. Создайте новую.");
        assertThat(card.isWaiting()).isFalse();
    }

    @Test
    void stillWaitingWhileLinkIsValidAndNotUsedYet() {
        when(host.api.createTelegramLink())
            .thenReturn(new TelegramLinkDto("https://t.me/test_bot?start=abc", Instant.now().plusSeconds(600)));
        card.render(null);
        click(button(card, "Подключить Telegram"));

        card.render(null);

        assertThat(card.isWaiting()).isTrue();
        assertThat(host.errors).isEmpty();
        assertThat(host.successes).isEmpty();
    }

    // ---------- переключатель ----------

    @Test
    void userTogglingSwitchOffCallsApiAndRefreshes() {
        card.render(channel("TELEGRAM", true, "ACTIVE", null, null));

        userTogglesCheckbox(toggle(), false);

        verify(host.api).setChannelEnabled("TELEGRAM", false);
        assertThat(host.refreshCount).isEqualTo(1);
        assertThat(host.successes).containsExactly("Уведомления выключены");
    }

    @Test
    void failedToggleRollsSwitchBackAndShowsError() {
        card.render(channel("TELEGRAM", true, "ACTIVE", null, null));
        doThrow(new NotificationApiException("Канал не подключён", null))
            .when(host.api).setChannelEnabled("TELEGRAM", false);

        userTogglesCheckbox(toggle(), false);

        // На сервере значение не изменилось: переключатель возвращается назад
        assertThat(toggle().getValue()).isTrue();
        assertThat(host.errors).containsExactly("Канал не подключён");
    }

    @Test
    void programmaticStateUpdateDoesNotTriggerApiCall() {
        // Обновление карточки по данным сервера не должно слать запрос обратно (иначе получился бы цикл)
        card.render(channel("TELEGRAM", false, "ACTIVE", null, null));
        card.render(channel("TELEGRAM", true, "ACTIVE", null, null));

        org.mockito.Mockito.verifyNoInteractions(host.api);
    }

    private Checkbox toggle() {
        return findAll(card, Checkbox.class).get(0);
    }

    private String statusText() {
        return findAll(card, Paragraph.class).get(0).getText();
    }
}
