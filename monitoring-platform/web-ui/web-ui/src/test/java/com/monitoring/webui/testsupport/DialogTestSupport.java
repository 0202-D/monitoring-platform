package com.monitoring.webui.testsupport;

import com.github.mvysny.kaributesting.v10.LocatorJ;
import com.github.mvysny.kaributesting.v10.MockVaadin;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.ComponentUtil;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.confirmdialog.ConfirmDialog;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Помощники для тестов диалогов. Диалог оказывается на странице не в момент open(), а в конце
 * "обмена с клиентом" (так устроен Vaadin), поэтому поиск и клики идут через Karibu-Testing:
 * он эмулирует этот обмен. Если API Karibu в вашей версии отличается, правки нужны только здесь.
 */
public final class DialogTestSupport {

    private DialogTestSupport() {
    }

    /** Клик Karibu требует, чтобы компонент был на странице. */
    public static <T extends Component> T attach(T component) {
        UI.getCurrent().add(component);
        return component;
    }

    /** Единственный открытый компонент указанного вида (диалог, окно подтверждения). */
    public static <T extends Component> T openDialog(Class<T> type) {
        return LocatorJ._get(type);
    }

    public static boolean noneOpen(Class<? extends Component> type) {
        return LocatorJ._find(type).isEmpty();
    }

    /** Поле, кнопка или флажок внутри компонента по подписи. */
    public static <T extends Component> T inside(Component scope, Class<T> type, String caption) {
        return LocatorJ._get(scope, type, spec -> spec.withCaption(caption));
    }

    public static Button buttonIn(Component scope, String caption) {
        return inside(scope, Button.class, caption);
    }

    /** Клик пользователя: включает обмен с клиентом, после которого открываются диалоги. */
    public static void click(Button button) {
        LocatorJ._click(button);
    }

    /** Нажатие "подтвердить" в окне подтверждения (его кнопки живут в самом веб-компоненте). */
    public static void confirm(ConfirmDialog dialog) {
        ComponentUtil.fireEvent(dialog, new ConfirmDialog.ConfirmEvent(dialog, true));
        MockVaadin.clientRoundtrip();
    }

    public static void cancel(ConfirmDialog dialog) {
        ComponentUtil.fireEvent(dialog, new ConfirmDialog.CancelEvent(dialog, true));
        MockVaadin.clientRoundtrip();
    }

    /** Вход под пользователем Keycloak с заданным полным именем. */
    public static void loginAs(String fullName) {
        OidcIdToken idToken = new OidcIdToken("token", Instant.now(), Instant.now().plusSeconds(300),
            Map.of("sub", "user-1", "name", fullName));
        DefaultOidcUser user = new DefaultOidcUser(List.of(new SimpleGrantedAuthority("ROLE_USER")), idToken);
        SecurityContextHolder.getContext().setAuthentication(
            new OAuth2AuthenticationToken(user, user.getAuthorities(), "keycloak"));
    }
}
