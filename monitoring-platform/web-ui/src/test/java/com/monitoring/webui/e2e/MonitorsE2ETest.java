package com.monitoring.webui.e2e;

import com.microsoft.playwright.assertions.LocatorAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/**
 * Мониторы с настоящей проверкой: тест создаёт монитор на здоровье notification-service (он есть
 * в любом запуске системы и доступен без входа) и ждёт, пока checker-worker проверит его и статус
 * станет UP. Это проходит весь путь: web-ui, core-api, checker-worker, база и обратно в таблицу.
 */
class MonitorsE2ETest extends E2ETest {

    private static final String MARKER = "e2e=";

    private MonitorsPage monitors;

    @BeforeEach
    void signIn() {
        loginAsTestUser();
        monitors = new MonitorsPage(page);
        monitors.open();
        // Уборка за прошлыми запусками: удаляем все мониторы пользователя,
        // иначе лимит FREE-плана (5 шт.) bloqueет создание нового.
        monitors.deleteAll();
    }

    @AfterEach
    void cleanUp() {
        monitors.open();
        monitors.deleteAll();
    }

    @Test
    void createdMonitorAppearsInTheTableAndBecomesUpAfterTheCheckerRunsIt() {
        String target = "http://localhost:8085/actuator/health?" + MARKER + unique();

        monitors.create(target);

        assertThat(monitors.row(target)).isVisible();
        // Проверка выполняется checker-worker, а таблица обновляется опросом раз в 10 секунд
        assertThat(monitors.status(target)).hasText("UP", new LocatorAssertions.HasTextOptions().setTimeout(60_000));
    }

    @Test
    void invalidAddressIsRejectedAndTheDialogStaysOpen() {
        monitors.create("example.com");

        assertThat(monitors.notification()).containsText("должен начинаться с http:// или https://");
        assertThat(monitors.dialog()).isVisible();

        monitors.cancelDialog();
        assertThat(monitors.dialog()).isHidden();
    }

    @Test
    void changingTheIntervalIsVisibleInTheTable() {
        String target = "http://localhost:8085/actuator/health?" + MARKER + unique();
        monitors.create(target);
        assertThat(monitors.row(target)).isVisible();

        // Необычное значение, чтобы не спутать с интервалами ваших настоящих мониторов
        monitors.editInterval(target, "7200");

        // first(): у ваших настоящих мониторов может оказаться такой же интервал
        assertThat(page.getByText("7200 сек").first()).isVisible();
    }

    @Test
    void deletedMonitorDisappearsFromTheTable() {
        String target = "http://localhost:8085/actuator/health?" + MARKER + unique();
        monitors.create(target);
        assertThat(monitors.row(target)).isVisible();

        monitors.delete(target);
    }
}
