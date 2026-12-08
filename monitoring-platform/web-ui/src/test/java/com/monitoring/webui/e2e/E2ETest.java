package com.monitoring.webui.e2e;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Основа сквозных тестов: настоящий браузер (Chromium) против настоящей, уже запущенной системы
 * (docker compose, core-api, checker-worker, notification-service, web-ui).
 *
 * По умолчанию эти тесты не запускаются: mvn test -pl web-ui -Pe2e
 * Видимый браузер:                       -De2e.headed=true
 * Другие адреса и пользователь:          -De2e.webUiUrl=... -De2e.mailpitUrl=... -De2e.username=... -De2e.password=...
 *
 * Если система не запущена, тесты пропускаются, а не падают. При падении теста скриншот страницы
 * сохраняется в target/e2e-artifacts.
 */
@Tag("e2e")
public abstract class E2ETest {

    protected static final String WEB_UI = System.getProperty("e2e.webUiUrl", "http://localhost:8083");
    protected static final String MAILPIT = System.getProperty("e2e.mailpitUrl", "http://localhost:8025");
    protected static final String USERNAME = System.getProperty("e2e.username", "testuser");
    protected static final String PASSWORD = System.getProperty("e2e.password", "test1234");

    private static Playwright playwright;
    private static Browser browser;

    protected BrowserContext context;
    protected Page page;

    @RegisterExtension
    final FailureArtifacts artifacts = new FailureArtifacts(() -> page);

    @BeforeAll
    static void startBrowser() {
        assumeTrue(isReachable(WEB_UI + "/register"),
            "web-ui недоступен по адресу " + WEB_UI + ": запустите систему (docker compose и четыре сервиса)");
        // Проверки ждут появления элементов: по умолчанию 5 секунд мало для первого открытия Vaadin
        PlaywrightAssertions.setDefaultAssertionTimeout(15_000);
        // Первый запуск скачивает браузер (около 150 МБ), поэтому он заметно дольше следующих
        playwright = Playwright.create();
        long slowMo = Long.getLong("e2e.slowMo", 0);
        browser = playwright.chromium().launch(
            new BrowserType.LaunchOptions()
                .setHeadless(!Boolean.getBoolean("e2e.headed"))
                .setSlowMo(slowMo));
    }

    @AfterAll
    static void stopBrowser() {
        if (browser != null) {
            browser.close();
        }
        if (playwright != null) {
            playwright.close();
        }
    }

    @BeforeEach
    void openPage() {
        context = newContext();
        page = context.newPage();
    }

    @AfterEach
    void closePage() {
        // Скриншот при падении делается раньше (см. FailureArtifacts), пока страница ещё открыта
        context.close();
    }

    /** Отдельный контекст: свои cookie и сессия, как другой браузер или окно инкогнито. */
    protected BrowserContext newContext() {
        BrowserContext created = browser.newContext(new Browser.NewContextOptions()
            .setLocale("ru-RU")
            .setViewportSize(1366, 900));
        created.setDefaultTimeout(15_000);
        // Первое открытие Vaadin в режиме разработки собирает фронтенд и может длиться больше минуты
        created.setDefaultNavigationTimeout(120_000);
        return created;
    }

    /** Вход через Keycloak: приложение перенаправляет на страницу входа и возвращает обратно. */
    protected static void loginAs(Page page, String username, String password) {
        page.navigate(WEB_UI + "/monitors");
        page.locator("#username").fill(username);
        page.locator("#password").fill(password);
        page.locator("#kc-login").click();
        assertThat(page.getByText("Добро пожаловать")).isVisible();
    }

    protected void loginAsTestUser() {
        loginAs(page, USERNAME, PASSWORD);
    }

    /** Уникальный суффикс, чтобы данные этого запуска не пересекались с чужими и прошлыми. */
    protected static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static boolean isReachable(String url) {
        try {
            HttpResponse<Void> response = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
                .send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(5)).GET().build(),
                    HttpResponse.BodyHandlers.discarding());
            return response.statusCode() < 500;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
