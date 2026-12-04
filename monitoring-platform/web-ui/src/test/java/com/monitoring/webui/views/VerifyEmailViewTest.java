package com.monitoring.webui.views;

import com.monitoring.webui.client.NotificationApiClient;
import com.monitoring.webui.client.NotificationApiClient.EmailLinkInvalidException;
import com.monitoring.webui.client.NotificationApiClient.NotificationApiException;
import com.monitoring.webui.client.dto.EmailConfirmedDto;
import com.monitoring.webui.testsupport.VaadinTestSupport;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.router.BeforeEnterEvent;
import com.vaadin.flow.router.Location;
import com.vaadin.flow.router.QueryParameters;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static com.monitoring.webui.testsupport.VaadinTestSupport.button;
import static com.monitoring.webui.testsupport.VaadinTestSupport.click;
import static com.monitoring.webui.testsupport.VaadinTestSupport.containsText;
import static com.monitoring.webui.testsupport.VaadinTestSupport.shownButtonTexts;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class VerifyEmailViewTest {

    private NotificationApiClient api;
    private VerifyEmailView view;

    @BeforeEach
    void setUp() {
        VaadinTestSupport.startVaadin();
        api = mock(NotificationApiClient.class);
        view = new VerifyEmailView(api);
    }

    @AfterEach
    void tearDown() {
        VaadinTestSupport.stopVaadin();
    }

    @Test
    void showsConfirmButtonAndDoesNotConfirmOnOpening() {
        view.beforeEnter(eventWithQuery(Map.of("token", List.of("link-token"))));

        assertThat(containsText(view, "Подтверждение адреса")).isTrue();
        assertThat(shownButtonTexts(view)).containsExactly("Подтвердить адрес");
        // Почтовые сервисы и антивирусы сами открывают ссылки из писем: подтверждение при открытии
        // сожгло бы токен раньше, чем человек увидит письмо. Только нажатие кнопки обращается к серверу
        verifyNoInteractions(api);
    }

    @Test
    void clickingConfirmSendsTheTokenFromTheLinkAndShowsMaskedAddress() {
        when(api.confirmEmail("link-token")).thenReturn(new EmailConfirmedDto("a***@example.com"));
        view.beforeEnter(eventWithQuery(Map.of("token", List.of("link-token"))));

        click(button(view, "Подтвердить адрес"));

        verify(api).confirmEmail("link-token");
        assertThat(containsText(view, "Адрес подтверждён")).isTrue();
        assertThat(containsText(view, "a***@example.com")).isTrue();
        assertThat(shownButtonTexts(view)).doesNotContain("Подтвердить адрес");
        assertThat(containsText(view, "Перейти в настройки")).isTrue();
    }

    @Test
    void invalidLinkExplainsWhatToDoNext() {
        when(api.confirmEmail("old-token")).thenThrow(new EmailLinkInvalidException(null));
        view.beforeEnter(eventWithQuery(Map.of("token", List.of("old-token"))));

        click(button(view, "Подтвердить адрес"));

        assertThat(containsText(view, "Ссылка недействительна")).isTrue();
        assertThat(containsText(view, "Запросите новое письмо")).isTrue();
        assertThat(shownButtonTexts(view)).doesNotContain("Подтвердить адрес");
    }

    @Test
    void temporaryFailureLetsThePersonTryAgain() {
        // Сбой сервера не должен выглядеть как "ссылка недействительна": человек решил бы, что она сгорела
        when(api.confirmEmail("link-token")).thenThrow(new NotificationApiException("недоступен", null));
        view.beforeEnter(eventWithQuery(Map.of("token", List.of("link-token"))));

        click(button(view, "Подтвердить адрес"));

        Button confirm = button(view, "Подтвердить адрес");
        assertThat(confirm.isEnabled()).isTrue();
        assertThat(containsText(view, "Ссылка недействительна")).isFalse();
    }

    @Test
    void missingTokenExplainsAndOffersNoConfirmButton() {
        view.beforeEnter(eventWithQuery(Map.of()));

        assertThat(containsText(view, "В ссылке нет кода подтверждения")).isTrue();
        assertThat(shownButtonTexts(view)).isEmpty();
        verifyNoInteractions(api);
    }

    @Test
    void blankTokenIsTreatedAsMissing() {
        view.beforeEnter(eventWithQuery(Map.of("token", List.of("  "))));

        assertThat(containsText(view, "В ссылке нет кода подтверждения")).isTrue();
        assertThat(shownButtonTexts(view)).isEmpty();
    }

    @Test
    void openingAnotherLinkReplacesThePreviousContent() {
        view.beforeEnter(eventWithQuery(Map.of()));
        view.beforeEnter(eventWithQuery(Map.of("token", List.of("link-token"))));

        assertThat(containsText(view, "В ссылке нет кода подтверждения")).isFalse();
        assertThat(shownButtonTexts(view)).containsExactly("Подтвердить адрес");
    }

    private static BeforeEnterEvent eventWithQuery(Map<String, List<String>> query) {
        BeforeEnterEvent event = mock(BeforeEnterEvent.class);
        when(event.getLocation()).thenReturn(new Location("verify-email", new QueryParameters(query)));
        return event;
    }
}
