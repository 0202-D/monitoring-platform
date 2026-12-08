package com.monitoring.webui.e2e;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;

import java.util.regex.Pattern;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/**
 * Страница мониторов глазами пользователя. Кнопки строки находятся по подписи с адресом монитора
 * ("Удалить монитор http://..."), а бейдж статуса по подсказке с тем же адресом: так не нужно
 * угадывать, какая строка таблицы чья.
 */
final class MonitorsPage {

    private final Page page;

    MonitorsPage(Page page) {
        this.page = page;
    }

    void open() {
        page.navigate(E2ETest.WEB_UI + "/monitors");
        assertThat(button("Добавить монитор")).isVisible();
    }

    void create(String target) {
        button("Добавить монитор").click();
        Locator dialog = dialog();
        assertThat(dialog).isVisible();
        dialog.getByLabel("URL / хост").fill(target);
        dialog.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Создать")).click();
        // Успешное создание закрывает диалог и добавляет строку в таблицу.
        // При ошибке (лимит плана, невалидный адрес) диалог остаётся открытым и появляется уведомление.
        // Ждём именно появления строки (успех) или уведомления с открытым диалогом (ошибка).
        boolean created = false;
        long deadline = System.currentTimeMillis() + 15_000;
        while (System.currentTimeMillis() < deadline) {
            if (row(target).isVisible()) {
                created = true;
                break;
            }
            if (dialog.isVisible() && notification().count() > 0) {
                break;
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        if (created) {
            assertThat(row(target)).isVisible();
        }
    }

    void cancelDialog() {
        dialog().getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Отмена")).click();
    }

    void editInterval(String target, String seconds) {
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Изменить монитор " + target)
            .setExact(true)).click();
        Locator dialog = dialog();
        assertThat(dialog).isVisible();
        dialog.getByLabel("Интервал проверки (сек)").fill(seconds);
        dialog.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Сохранить")).click();
    }

    void delete(String target) {
        Locator deleteButton = page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Удалить монитор " + target)
            .setExact(true));
        deleteButton.click();
        confirmDeletion();
        // Кнопка удаления есть только в строке таблицы. Если она исчезла — монитор удалён из таблицы.
        // Проверка по row(target) ненадёжна: текст URL остаётся в закрытом ConfirmDialog.
        assertThat(deleteButton).hasCount(0);
    }

    /** Удаляет все мониторы пользователя: гарантирует чистое состояние перед каждым тестом. */
    void deleteAll() {
        while (true) {
            Locator deleteButtons = page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions()
                .setName(Pattern.compile("Удалить монитор .*")));
            if (deleteButtons.count() == 0) {
                break;
            }
            deleteButtons.first().click();
            confirmDeletion();
        }
    }

    /** Удаляет все мониторы, адрес которых содержит метку: уборка за упавшими прошлыми запусками. */
    void deleteAllContaining(String marker) {
        while (true) {
            Locator deleteButtons = page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions()
                .setName(Pattern.compile("Удалить монитор .*" + Pattern.quote(marker) + ".*")));
            if (deleteButtons.count() == 0) {
                break;
            }
            deleteButtons.first().click();
            confirmDeletion();
        }
    }

    Locator row(String target) {
        return page.getByText(target, new Page.GetByTextOptions().setExact(true));
    }

    Locator status(String target) {
        return page.locator("span[theme~='badge'][title='Статус монитора " + target + "']");
    }

    Locator notification() {
        return page.locator("vaadin-notification-card");
    }

    Locator dialog() {
        return page.locator("vaadin-dialog-overlay");
    }

    private void confirmDeletion() {
        Locator confirmation = page.locator("vaadin-confirm-dialog-overlay");
        assertThat(confirmation).isVisible();
        confirmation.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Удалить").setExact(true)).click();
        assertThat(confirmation).isHidden();
    }

    private Locator button(String name) {
        return page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(name));
    }
}
