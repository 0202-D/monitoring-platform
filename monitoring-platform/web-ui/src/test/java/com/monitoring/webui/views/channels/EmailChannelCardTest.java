package com.monitoring.webui.views.channels;

import com.monitoring.webui.client.NotificationApiClient.NotificationApiException;
import com.monitoring.webui.client.dto.EmailVerificationDto;
import com.monitoring.webui.testsupport.RecordingHost;
import com.monitoring.webui.testsupport.VaadinTestSupport;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.html.Paragraph;
import com.vaadin.flow.component.textfield.EmailField;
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EmailChannelCardTest {

    private static final String HINT = "a***@example.com";

    private RecordingHost host;
    private EmailChannelCard card;

    @BeforeEach
    void setUp() {
        VaadinTestSupport.startVaadin();
        host = new RecordingHost();
        card = new EmailChannelCard(host);
    }

    @AfterEach
    void tearDown() {
        VaadinTestSupport.stopVaadin();
    }

    // ---------- пять состояний карточки ----------

    @Test
    void notConnectedShowsAddressFormOnly() {
        card.render(null);

        assertThat(badgeText(card)).isEqualTo("Не подключён");
        assertThat(isShown(addressField())).isTrue();
        assertThat(shownButtonTexts(card)).containsExactly("Отправить письмо");
        assertThat(isShown(toggle())).isFalse();
        assertThat(card.isWaiting()).isFalse();
    }

    @Test
    void pendingVerificationWaitsAndOffersToEnterAddressAgain() {
        card.render(channel("EMAIL", true, "PENDING_VERIFICATION", null, HINT));

        assertThat(badgeText(card)).isEqualTo("Ждёт подтверждения");
        assertThat(statusText()).contains(HINT).contains("не приходят");
        assertThat(shownButtonTexts(card)).containsExactly("Указать адрес заново", "Отвязать");
        assertThat(isShown(toggle())).isFalse();
        // Пока адрес не подтверждён, страница опрашивает сервер
        assertThat(card.isWaiting()).isTrue();
        assertThat(isShown(addressField())).isFalse();
    }

    @Test
    void enabledShowsMaskedAddressSwitchAndChangeOptions() {
        card.render(channel("EMAIL", true, "ACTIVE", null, HINT));

        assertThat(badgeText(card)).isEqualTo("Включено");
        assertThat(statusText()).isEqualTo("Уведомления приходят на " + HINT + ".");
        assertThat(shownButtonTexts(card)).containsExactly("Изменить адрес", "Отвязать");
        assertThat(isShown(toggle())).isTrue();
        assertThat(toggle().getValue()).isTrue();
        assertThat(card.isWaiting()).isFalse();
    }

    @Test
    void pausedByUserShowsSwitchOff() {
        card.render(channel("EMAIL", false, "ACTIVE", null, HINT));

        assertThat(badgeText(card)).isEqualTo("Выключено");
        assertThat(toggle().getValue()).isFalse();
        assertThat(statusText()).contains("Вы выключили уведомления на email").contains(HINT);
    }

    @Test
    void brokenChannelShowsReasonAndLetsEnterNewAddress() {
        card.render(channel("EMAIL", true, "BROKEN", "Почтовый сервер отклонил адрес", HINT));

        assertThat(badgeText(card)).isEqualTo("Требует внимания");
        assertThat(statusText()).contains("Почтовый сервер отклонил адрес").contains("Укажите адрес заново");
        assertThat(isShown(addressField())).isTrue();
        assertThat(shownButtonTexts(card)).containsExactly("Отправить письмо", "Отвязать");
        assertThat(isShown(toggle())).isFalse();
    }

    // ---------- отправка адреса ----------

    @Test
    void sendRequestsVerificationForTrimmedAddressAndClearsField() {
        when(host.api.requestEmailVerification("alice@example.com"))
            .thenReturn(new EmailVerificationDto(HINT, Instant.now().plusSeconds(86_400)));
        card.render(null);
        addressField().setValue("  alice@example.com ");

        click(button(card, "Отправить письмо"));

        verify(host.api).requestEmailVerification("alice@example.com");
        assertThat(addressField().getValue()).isEmpty();
        assertThat(host.successes).containsExactly("Письмо отправлено. Проверьте почту.");
        assertThat(host.refreshCount).isEqualTo(1);
    }

    @Test
    void emptyAddressIsRejectedWithoutCallingServer() {
        card.render(null);
        addressField().setValue("   ");

        click(button(card, "Отправить письмо"));

        assertThat(host.errors).containsExactly("Укажите адрес электронной почты");
        verify(host.api, never()).requestEmailVerification(anyString());
        assertThat(host.refreshCount).isZero();
    }

    @Test
    void serverErrorIsShownAndTypedAddressIsKept() {
        when(host.api.requestEmailVerification("alice@example.com"))
            .thenThrow(new NotificationApiException("Письмо уже отправлено. Повторить можно через минуту", null));
        card.render(null);
        addressField().setValue("alice@example.com");

        click(button(card, "Отправить письмо"));

        assertThat(host.errors).containsExactly("Письмо уже отправлено. Повторить можно через минуту");
        // человеку не нужно вводить адрес заново
        assertThat(addressField().getValue()).isEqualTo("alice@example.com");
        assertThat(host.refreshCount).isZero();
    }

    // ---------- смена адреса ----------

    @Test
    void changeAddressRevealsFormAndCancelHidesItAgain() {
        card.render(channel("EMAIL", true, "ACTIVE", null, HINT));

        click(button(card, "Изменить адрес"));

        assertThat(isShown(addressField())).isTrue();
        assertThat(shownButtonTexts(card)).containsExactly("Отправить письмо", "Отмена", "Отвязать");
        assertThat(addressField().getHelperText()).contains("Пока новый адрес не подтверждён");

        click(button(card, "Отмена"));

        assertThat(isShown(addressField())).isFalse();
        assertThat(shownButtonTexts(card)).containsExactly("Изменить адрес", "Отвязать");
    }

    @Test
    void helperTextForFirstAddressDoesNotWarnAboutOldAddress() {
        card.render(null);

        assertThat(addressField().getHelperText()).contains("Мы отправим на этот адрес письмо");
    }

    @Test
    void stateChangeCancelsEditing() {
        card.render(channel("EMAIL", true, "ACTIVE", null, HINT));
        click(button(card, "Изменить адрес"));

        // Адрес успели сменить в другой вкладке: карточка в новом состоянии, форма редактирования закрывается
        card.render(channel("EMAIL", true, "PENDING_VERIFICATION", null, HINT));

        assertThat(isShown(addressField())).isFalse();
    }

    // ---------- подтверждение в другой вкладке ----------

    @Test
    void confirmationElsewhereShowsSuccessOnce() {
        card.render(channel("EMAIL", true, "PENDING_VERIFICATION", null, HINT));

        card.render(channel("EMAIL", true, "ACTIVE", null, HINT));
        card.render(channel("EMAIL", true, "ACTIVE", null, HINT));

        assertThat(host.successes).containsExactly("Адрес подтверждён: " + HINT);
        assertThat(card.isWaiting()).isFalse();
    }

    @Test
    void noCongratulationsWhenAddressWasNotConfirmed() {
        // Поздравление нужно только при переходе "ждёт подтверждения" -> "включено":
        // если пользователь отвязал канал или выключил его, радоваться нечему
        card.render(channel("EMAIL", true, "PENDING_VERIFICATION", null, HINT));

        card.render(channel("EMAIL", false, "ACTIVE", null, HINT));

        assertThat(host.successes).isEmpty();
    }

    // ---------- переключатель ----------

    @Test
    void userTogglingSwitchCallsApiWithEmailType() {
        card.render(channel("EMAIL", true, "ACTIVE", null, HINT));

        userTogglesCheckbox(toggle(), false);

        verify(host.api).setChannelEnabled("EMAIL", false);
        assertThat(host.successes).containsExactly("Уведомления выключены");
    }

    private EmailField addressField() {
        return findAll(card, EmailField.class).get(0);
    }

    private Checkbox toggle() {
        return findAll(card, Checkbox.class).get(0);
    }

    private String statusText() {
        return findAll(card, Paragraph.class).get(0).getText();
    }
}
