package com.monitoring.webui.views.channels;

import com.monitoring.webui.client.NotificationApiClient.NotificationApiException;
import com.monitoring.webui.testsupport.RecordingHost;
import com.monitoring.webui.testsupport.VaadinTestSupport;
import com.vaadin.flow.component.confirmdialog.ConfirmDialog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static com.monitoring.webui.testsupport.DialogTestSupport.attach;
import static com.monitoring.webui.testsupport.DialogTestSupport.buttonIn;
import static com.monitoring.webui.testsupport.DialogTestSupport.cancel;
import static com.monitoring.webui.testsupport.DialogTestSupport.click;
import static com.monitoring.webui.testsupport.DialogTestSupport.confirm;
import static com.monitoring.webui.testsupport.DialogTestSupport.openDialog;
import static com.monitoring.webui.testsupport.TestData.channel;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** Отвязка канала всегда идёт через окно подтверждения: случайный клик не должен лишать человека уведомлений. */
class ChannelCardDisconnectTest {

    private RecordingHost host;

    @BeforeEach
    void setUp() {
        VaadinTestSupport.startVaadin();
        host = new RecordingHost();
    }

    @AfterEach
    void tearDown() {
        VaadinTestSupport.stopVaadin();
    }

    // ---------- Telegram ----------

    @Test
    void telegramDisconnectAsksForConfirmationAndThenUnlinks() {
        TelegramChannelCard card = attach(new TelegramChannelCard(host));
        card.render(channel("TELEGRAM", true, "ACTIVE", null, null));

        click(buttonIn(card, "Отвязать"));

        ConfirmDialog confirmation = openDialog(ConfirmDialog.class);
        // Пока человек не подтвердил, ничего не происходит
        verifyNoInteractions(host.api);

        confirm(confirmation);

        verify(host.api).unlinkChannel("telegram");
        assertThat(host.refreshCount).isEqualTo(1);
        assertThat(host.successes).containsExactly("Telegram отвязан");
    }

    @Test
    void telegramDisconnectCancelledDoesNothing() {
        TelegramChannelCard card = attach(new TelegramChannelCard(host));
        card.render(channel("TELEGRAM", true, "ACTIVE", null, null));
        click(buttonIn(card, "Отвязать"));

        cancel(openDialog(ConfirmDialog.class));

        verifyNoInteractions(host.api);
        assertThat(host.refreshCount).isZero();
        assertThat(host.successes).isEmpty();
    }

    @Test
    void telegramDisconnectFailureShowsErrorAndDoesNotRefresh() {
        doThrow(new NotificationApiException("Не удалось отвязать канал", null))
            .when(host.api).unlinkChannel("telegram");
        TelegramChannelCard card = attach(new TelegramChannelCard(host));
        card.render(channel("TELEGRAM", true, "ACTIVE", null, null));
        click(buttonIn(card, "Отвязать"));

        confirm(openDialog(ConfirmDialog.class));

        assertThat(host.errors).containsExactly("Не удалось отвязать канал");
        assertThat(host.successes).isEmpty();
        assertThat(host.refreshCount).isZero();
    }

    // ---------- email ----------

    @Test
    void emailDisconnectAsksForConfirmationAndThenUnlinks() {
        EmailChannelCard card = attach(new EmailChannelCard(host));
        card.render(channel("EMAIL", true, "ACTIVE", null, "a***@example.com"));

        click(buttonIn(card, "Отвязать"));

        ConfirmDialog confirmation = openDialog(ConfirmDialog.class);
        verifyNoInteractions(host.api);

        confirm(confirmation);

        verify(host.api).unlinkChannel("email");
        assertThat(host.refreshCount).isEqualTo(1);
        assertThat(host.successes).containsExactly("Email отвязан");
    }

    @Test
    void emailDisconnectIsAlsoAvailableWhileAddressAwaitsConfirmation() {
        // Человек ошибся адресом и хочет отозвать ожидающее подтверждение
        EmailChannelCard card = attach(new EmailChannelCard(host));
        card.render(channel("EMAIL", true, "PENDING_VERIFICATION", null, "a***@example.com"));

        click(buttonIn(card, "Отвязать"));
        confirm(openDialog(ConfirmDialog.class));

        verify(host.api).unlinkChannel("email");
    }

    @Test
    void emailDisconnectCancelledDoesNothing() {
        EmailChannelCard card = attach(new EmailChannelCard(host));
        card.render(channel("EMAIL", true, "ACTIVE", null, "a***@example.com"));
        click(buttonIn(card, "Отвязать"));

        cancel(openDialog(ConfirmDialog.class));

        verifyNoInteractions(host.api);
        assertThat(host.refreshCount).isZero();
    }

    @Test
    void emailDisconnectFailureShowsError() {
        doThrow(new NotificationApiException("Не удалось отвязать канал", null))
            .when(host.api).unlinkChannel("email");
        EmailChannelCard card = attach(new EmailChannelCard(host));
        card.render(channel("EMAIL", true, "ACTIVE", null, "a***@example.com"));
        click(buttonIn(card, "Отвязать"));

        confirm(openDialog(ConfirmDialog.class));

        assertThat(host.errors).containsExactly("Не удалось отвязать канал");
        assertThat(host.successes).isEmpty();
    }
}
