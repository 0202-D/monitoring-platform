package com.monitoring.webui.views;

import com.monitoring.webui.keycloak.KeycloakAdminClient;
import com.monitoring.webui.keycloak.KeycloakAdminClient.UserRegistrationException;
import com.monitoring.webui.testsupport.VaadinTestSupport;
import com.vaadin.flow.component.textfield.EmailField;
import com.vaadin.flow.component.textfield.PasswordField;
import com.vaadin.flow.component.textfield.TextField;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static com.monitoring.webui.testsupport.VaadinTestSupport.button;
import static com.monitoring.webui.testsupport.VaadinTestSupport.click;
import static com.monitoring.webui.testsupport.VaadinTestSupport.field;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Если KeycloakAdminClient лежит в другом пакете, поправьте import выше: тест предполагает
 * com.monitoring.webui.client.
 */
class RegistrationViewTest {

    private KeycloakAdminClient keycloak;
    private RegistrationView view;

    @BeforeEach
    void setUp() {
        VaadinTestSupport.startVaadin();
        keycloak = mock(KeycloakAdminClient.class);
        view = new RegistrationView(keycloak);
    }

    @AfterEach
    void tearDown() {
        VaadinTestSupport.stopVaadin();
    }

    @Test
    void createsUserWithEnteredData() {
        fillValidForm();

        click(button(view, "Зарегистрироваться"));

        verify(keycloak).createUser("alice", "alice@example.com", "Alice", "Smith", "secret123");
    }

    @Test
    void emptyRequiredFieldsDoNotReachKeycloak() {
        click(button(view, "Зарегистрироваться"));

        verifyNoInteractions(keycloak);
    }

    @Test
    void eachRequiredFieldIsEnforced() {
        fillValidForm();
        field(view, TextField.class, "Имя пользователя").setValue("");
        click(button(view, "Зарегистрироваться"));

        fillValidForm();
        field(view, EmailField.class, "Email").setValue("");
        click(button(view, "Зарегистрироваться"));

        fillValidForm();
        field(view, PasswordField.class, "Пароль").setValue("");
        click(button(view, "Зарегистрироваться"));

        verifyNoInteractions(keycloak);
    }

    @Test
    void mismatchedPasswordsDoNotReachKeycloak() {
        fillValidForm();
        field(view, PasswordField.class, "Повторите пароль").setValue("another-password");

        click(button(view, "Зарегистрироваться"));

        verifyNoInteractions(keycloak);
    }

    @Test
    void tooShortPasswordDoesNotReachKeycloak() {
        fillValidForm();
        field(view, PasswordField.class, "Пароль").setValue("short");
        field(view, PasswordField.class, "Повторите пароль").setValue("short");

        click(button(view, "Зарегистрироваться"));

        verifyNoInteractions(keycloak);
    }

    @Test
    void keycloakRejectionIsShownInsteadOfBreakingThePage() {
        doThrow(new UserRegistrationException("Пользователь с таким именем или email уже существует", null))
            .when(keycloak).createUser("alice", "alice@example.com", "Alice", "Smith", "secret123");
        fillValidForm();

        // Необработанное исключение в обработчике клика уронило бы сессию ("Connection lost" в браузере)
        assertThatCode(() -> click(button(view, "Зарегистрироваться"))).doesNotThrowAnyException();
    }

    private void fillValidForm() {
        field(view, TextField.class, "Имя пользователя").setValue("alice");
        field(view, EmailField.class, "Email").setValue("alice@example.com");
        field(view, TextField.class, "Имя").setValue("Alice");
        field(view, TextField.class, "Фамилия").setValue("Smith");
        field(view, PasswordField.class, "Пароль").setValue("secret123");
        field(view, PasswordField.class, "Повторите пароль").setValue("secret123");
    }
}
