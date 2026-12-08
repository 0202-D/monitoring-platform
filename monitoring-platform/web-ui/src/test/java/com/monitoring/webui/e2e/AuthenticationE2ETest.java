package com.monitoring.webui.e2e;

import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;
import org.junit.jupiter.api.Test;

import java.util.regex.Pattern;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

class AuthenticationE2ETest extends E2ETest {

    @Test
    void anonymousVisitorIsSentToKeycloakAndComesBackAfterLogin() {
        page.navigate(WEB_UI + "/monitors");

        // Защищённая страница без входа ведёт на Keycloak
        assertThat(page).hasURL(Pattern.compile(".*/realms/monitoring-platform/.*"));
        assertThat(page.locator("#username")).isVisible();

        page.locator("#username").fill(USERNAME);
        page.locator("#password").fill(PASSWORD);
        page.locator("#kc-login").click();

        assertThat(page).hasURL(Pattern.compile(".*/monitors(\\?.*)?$"));
        assertThat(page.getByText("Добро пожаловать")).isVisible();
    }

    @Test
    void wrongPasswordKeepsThePersonOnTheLoginPage() {
        page.navigate(WEB_UI + "/monitors");

        page.locator("#username").fill(USERNAME);
        page.locator("#password").fill("not-the-password");
        page.locator("#kc-login").click();

        // Остаёмся на странице входа Keycloak и в приложение не попадаем
        assertThat(page).hasURL(Pattern.compile(".*/realms/monitoring-platform/.*"));
        assertThat(page.locator("#username")).isVisible();
        assertThat(page.getByText("Добро пожаловать")).hasCount(0);
    }

    @Test
    void logoutEndsTheSessionSoTheProtectedPageAsksForLoginAgain() {
        loginAsTestUser();
        String before = page.url();

        page.getByText("Выйти").click();
        // Выход идёт цепочкой перенаправлений через Keycloak: ждём её конца, а не обрываем переходом
        page.waitForURL(url -> !url.equals(before) && !url.contains("logout"));

        page.navigate(WEB_UI + "/monitors");

        // Сессия закрыта и в приложении, и в Keycloak: вход снова просит пароль
        assertThat(page.locator("#username")).isVisible();
    }

    @Test
    void registrationPageIsOpenToAnonymousVisitors() {
        page.navigate(WEB_UI + "/register");

        assertThat(page.getByRole(AriaRole.HEADING, new Page.GetByRoleOptions().setName("Регистрация"))).isVisible();
        assertThat(page).hasURL(Pattern.compile(".*/register$"));
    }
}
