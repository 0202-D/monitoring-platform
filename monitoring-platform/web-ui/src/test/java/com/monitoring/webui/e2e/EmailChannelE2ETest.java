package com.monitoring.webui.e2e;

import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.assertions.LocatorAssertions;
import com.microsoft.playwright.options.AriaRole;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.regex.Pattern;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Привязка email от ввода адреса до включённого канала. Письмо читается из Mailpit, а ссылка
 * подтверждения открывается в ОТДЕЛЬНОМ браузерном контексте без входа, как человек, открывший
 * письмо в другом браузере.
 */
class EmailChannelE2ETest extends E2ETest {

    private static final Duration SLOW = Duration.ofSeconds(30);

    private final Mailpit mailpit = new Mailpit(MAILPIT);

    private Locator card;

    @BeforeEach
    void openSettings() {
        assumeTrue(mailpit.isReachable(), "Mailpit недоступен по адресу " + MAILPIT + ": запустите docker compose");
        loginAsTestUser();
        page.navigate(WEB_UI + "/settings");
        card = page.locator("#email-channel-card");
        // Ждём, пока карточка загрузится (бейдж с любым текстом)
        assertThat(badge()).hasText(Pattern.compile(".+"));
        unlinkIfConnected();
    }

    @AfterEach
    void cleanUp() {
        page.navigate(WEB_UI + "/settings");
        card = page.locator("#email-channel-card");
        assertThat(badge()).hasText(Pattern.compile(".+"));
        unlinkIfConnected();
    }

    @Test
    void addressBecomesActiveOnlyAfterTheLinkFromTheLetterIsConfirmed() {
        String address = "e2e-" + unique() + "@example.com";

        card.getByLabel("Адрес электронной почты").fill(address);
        button(card, "Отправить письмо").click();
        assertThat(badge()).hasText("Ждёт подтверждения");

        // Письмо приходит в Mailpit, ссылка из него ведёт на публичную страницу подтверждения
        String link = mailpit.waitForVerificationLink(address, Duration.ofSeconds(15));

        try (BrowserContext anonymous = newContext()) {
            Page visitor = anonymous.newPage();
            visitor.navigate(link);
            assertThat(visitor.getByRole(AriaRole.HEADING, new Page.GetByRoleOptions().setName("Подтверждение адреса")))
                .isVisible();

            // Открытие ссылки (как это делает почтовый антивирус) адрес НЕ подтверждает
            page.waitForTimeout(7_000);
            assertThat(badge()).hasText("Ждёт подтверждения");

            visitor.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Подтвердить адрес")).click();
            assertThat(visitor.getByText("Адрес подтверждён")).isVisible();

            // Ссылка одноразовая: повторное подтверждение отклоняется
            visitor.navigate(link);
            visitor.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Подтвердить адрес")).click();
            assertThat(visitor.getByText("Ссылка недействительна")).isVisible();
        }

        // Страница настроек сама замечает подтверждение (опрос раз в 3 секунды)
        assertThat(badge()).hasText("Включено", new LocatorAssertions.HasTextOptions().setTimeout(SLOW.toMillis()));
        assertThat(card).containsText("e***@example.com");
    }

    @Test
    void confirmedChannelCanBeSwitchedOffAndOn() {
        connectEmail("e2e-" + unique() + "@example.com");
        // Сам флажок в Vaadin визуально скрыт: пользователь нажимает на подпись, так же делает и тест
        Locator toggleLabel = card.getByText("Получать уведомления на email");

        toggleLabel.click();
        assertThat(badge()).hasText("Выключено");

        toggleLabel.click();
        assertThat(badge()).hasText("Включено");
    }

    @Test
    void changingTheAddressSuspendsEmailUntilTheNewOneIsConfirmed() {
        connectEmail("e2e-" + unique() + "@example.com");

        button(card, "Изменить адрес").click();
        card.getByLabel("Адрес электронной почты").fill("e2e-" + unique() + "@example.com");
        button(card, "Отправить письмо").click();

        // Старый адрес перестаёт получать письма сразу, новый ещё не подтверждён
        assertThat(badge()).hasText("Ждёт подтверждения");
    }

    // ---------- вспомогательные методы ----------

    /** Привязывает адрес полностью: ввод, письмо, подтверждение по ссылке. */
    private void connectEmail(String address) {
        card.getByLabel("Адрес электронной почты").fill(address);
        button(card, "Отправить письмо").click();
        assertThat(badge()).hasText("Ждёт подтверждения");

        String link = mailpit.waitForVerificationLink(address, Duration.ofSeconds(15));
        try (BrowserContext anonymous = newContext()) {
            Page visitor = anonymous.newPage();
            visitor.navigate(link);
            visitor.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Подтвердить адрес")).click();
            assertThat(visitor.getByText("Адрес подтверждён")).isVisible();
        }
        assertThat(badge()).hasText("Включено", new LocatorAssertions.HasTextOptions().setTimeout(SLOW.toMillis()));
    }

    /** Предыдущий запуск мог оставить канал привязанным: начинаем с чистой карточки. */
    private void unlinkIfConnected() {
        Locator unlink = button(card, "Отвязать");
        if (unlink.isVisible()) {
            unlink.click();
            Locator confirmation = page.locator("vaadin-confirm-dialog-overlay");
            assertThat(confirmation).isVisible();
            confirmation.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Отвязать").setExact(true)).click();
            assertThat(badge()).hasText("Не подключён");
        }
    }

    private Locator badge() {
        return card.locator("span[theme~='badge']");
    }

    private static Locator button(Locator scope, String name) {
        return scope.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName(name).setExact(true));
    }
}
