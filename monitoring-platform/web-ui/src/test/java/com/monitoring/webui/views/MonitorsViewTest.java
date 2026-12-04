package com.monitoring.webui.views;

import com.monitoring.webui.client.CoreApiClient;
import com.monitoring.webui.client.CoreApiClient.CoreApiException;
import com.monitoring.webui.client.dto.MonitorDto;
import com.monitoring.webui.testsupport.VaadinTestSupport;
import com.vaadin.flow.component.ComponentUtil;
import com.vaadin.flow.component.PollEvent;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.grid.Grid;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.monitoring.webui.testsupport.TestData.monitor;
import static com.monitoring.webui.testsupport.VaadinTestSupport.containsText;
import static com.monitoring.webui.testsupport.VaadinTestSupport.findAll;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Экран мониторов без диалогов: приветствие, загрузка списка по опросу и жизненный цикл опроса.
 * Диалоги создания, изменения и удаления проверяются отдельным набором тестов.
 */
class MonitorsViewTest {

    private static final int AUTO_REFRESH_INTERVAL_MS = 10_000;

    private CoreApiClient api;

    @BeforeEach
    void setUp() {
        VaadinTestSupport.startVaadin();
        api = mock(CoreApiClient.class);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        VaadinTestSupport.stopVaadin();
    }

    // ---------- приветствие ----------

    @Test
    void greetsUserByFullName() {
        loginWithClaims(Map.of("sub", "user-1", "name", "Alice Smith", "email", "alice@example.com"));

        MonitorsView view = new MonitorsView(api);

        assertThat(containsText(view, "Добро пожаловать, Alice Smith!")).isTrue();
    }

    @Test
    void greetsByEmailWhenNameIsUnknown() {
        loginWithClaims(Map.of("sub", "user-1", "email", "alice@example.com"));

        MonitorsView view = new MonitorsView(api);

        assertThat(containsText(view, "Добро пожаловать, alice@example.com!")).isTrue();
    }

    @Test
    void greetsGuestForNonOidcPrincipal() {
        SecurityContextHolder.getContext().setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated("someone", "n/a", List.of()));

        MonitorsView view = new MonitorsView(api);

        assertThat(containsText(view, "Добро пожаловать, гость!")).isTrue();
    }

    // ---------- загрузка списка ----------

    @Test
    void pollLoadsMonitorsIntoTheTable() {
        loginWithClaims(Map.of("sub", "user-1", "name", "Alice"));
        doReturn(List.of(
            monitor("HTTP", "https://example.com", "UP"),
            monitor("DNS", "example.com MX", "WARNING"))).when(api).listMonitors();
        MonitorsView view = new MonitorsView(api);
        UI.getCurrent().add(view);

        firePoll();

        assertThat(grid(view).getGenericDataView().getItems().map(MonitorDto::targetUrl).toList())
            .containsExactly("https://example.com", "example.com MX");
    }

    @Test
    void pollReplacesTheTableWithFreshData() {
        loginWithClaims(Map.of("sub", "user-1", "name", "Alice"));
        doReturn(List.of(monitor("HTTP", "https://example.com", "UNKNOWN"))).when(api).listMonitors();
        MonitorsView view = new MonitorsView(api);
        UI.getCurrent().add(view);
        firePoll();

        doReturn(List.of(monitor("HTTP", "https://example.com", "DOWN"))).when(api).listMonitors();
        firePoll();

        assertThat(grid(view).getGenericDataView().getItems().map(MonitorDto::currentStatus).toList())
            .containsExactly("DOWN");
    }

    @Test
    void failedPollIsQuietAndKeepsPreviousData() {
        // Пока core-api недоступен, пользователь не должен видеть новое сообщение каждые 10 секунд
        loginWithClaims(Map.of("sub", "user-1", "name", "Alice"));
        doReturn(List.of(monitor("HTTP", "https://example.com", "UP"))).when(api).listMonitors();
        MonitorsView view = new MonitorsView(api);
        UI.getCurrent().add(view);
        firePoll();

        doThrow(new CoreApiException("core-api недоступен", null)).when(api).listMonitors();

        assertThatCode(MonitorsViewTest::firePoll).doesNotThrowAnyException();
        assertThat(grid(view).getGenericDataView().getItems().count()).isEqualTo(1L);
    }

    // ---------- жизненный цикл опроса ----------

    @Test
    void attachingStartsPollingAndLeavingStopsIt() {
        loginWithClaims(Map.of("sub", "user-1", "name", "Alice"));
        MonitorsView view = new MonitorsView(api);

        UI.getCurrent().add(view);
        assertThat(UI.getCurrent().getPollInterval()).isEqualTo(AUTO_REFRESH_INTERVAL_MS);

        view.removeFromParent();
        // Интервал опроса относится ко всему UI: если его не выключить, опрос продолжится на других страницах
        assertThat(UI.getCurrent().getPollInterval()).isEqualTo(-1);
    }

    @Test
    void pollAfterLeavingThePageDoesNotCallTheServer() {
        loginWithClaims(Map.of("sub", "user-1", "name", "Alice"));
        MonitorsView view = new MonitorsView(api);
        UI.getCurrent().add(view);
        view.removeFromParent();

        // Конструктор уже вызвал listMonitors() — сбрасываем историю вызовов
        clearInvocations(api);

        firePoll();

        verifyNoInteractions(api);
    }

    // ---------- вспомогательные методы ----------

    private static void loginWithClaims(Map<String, Object> claims) {
        OidcIdToken idToken = new OidcIdToken("token", Instant.now(), Instant.now().plusSeconds(300), new HashMap<>(claims));
        DefaultOidcUser user = new DefaultOidcUser(List.of(new SimpleGrantedAuthority("ROLE_USER")), idToken);
        SecurityContextHolder.getContext().setAuthentication(
            new OAuth2AuthenticationToken(user, user.getAuthorities(), "keycloak"));
    }

    private static void firePoll() {
        ComponentUtil.fireEvent(UI.getCurrent(), new PollEvent(UI.getCurrent(), true));
    }

    @SuppressWarnings("unchecked")
    private static Grid<MonitorDto> grid(MonitorsView view) {
        return (Grid<MonitorDto>) findAll(view, Grid.class).get(0);
    }
}
