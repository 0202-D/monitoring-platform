package com.monitoring.webui.e2e;

import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;
import org.junit.jupiter.api.Test;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/**
 * Регистрация создаёт настоящего пользователя в Keycloak и оставляет его там: имена начинаются с
 * "e2e-", их можно удалить в консоли администратора Keycloak (Users, поиск "e2e-").
 */
class RegistrationE2ETest extends E2ETest {

    @Test
    void mismatchedPasswordsAreRejectedWithAnExplanation() {
        page.navigate(WEB_UI + "/register");
        fillForm("e2e-" + unique(), "Secret123", "Another456");

        page.getByRole(AriaRole.BUTTON,
            new Page.GetByRoleOptions().setName("Зарегистрироваться")).click();

        assertThat(page.locator("vaadin-notification-card")).containsText("Пароли не совпадают");
    }

    @Test
    void newUserCanRegisterAndThenSignIn() {
        String username = "e2e-" + unique();
        page.navigate(WEB_UI + "/register");
        fillForm(username, "Secret123", "Secret123");

        page.getByRole(AriaRole.BUTTON,
            new Page.GetByRoleOptions().setName("Зарегистрироваться")).click();
        assertThat(page.locator("vaadin-notification-card")).containsText("Регистрация прошла успешно");

        // Новый пользователь входит через Keycloak и видит своё имя
        loginAs(page, username, "Secret123");
        assertThat(page.getByText("E2E Tester")).isVisible();
    }

    private void fillForm(String username, String password, String passwordRepeat) {
        page.getByLabel("Имя пользователя", new Page.GetByLabelOptions().setExact(true)).fill(username);
        page.getByLabel("Email", new Page.GetByLabelOptions().setExact(true)).fill(username + "@example.com");
        page.getByLabel("Имя", new Page.GetByLabelOptions().setExact(true)).fill("E2E");
        page.getByLabel("Фамилия", new Page.GetByLabelOptions().setExact(true)).fill("Tester");
        page.getByLabel("Пароль", new Page.GetByLabelOptions().setExact(true)).fill(password);
        page.getByLabel("Повторите пароль", new Page.GetByLabelOptions().setExact(true)).fill(passwordRepeat);
    }
}
