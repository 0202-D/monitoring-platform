package com.monitoring.webui.testsupport;

import com.github.mvysny.kaributesting.v10.MockVaadin;
import com.monitoring.webui.views.SettingsView;
import com.vaadin.flow.component.AbstractField;
import com.vaadin.flow.component.ClickEvent;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.ComponentUtil;
import com.vaadin.flow.component.HasLabel;
import com.vaadin.flow.component.HasText;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.router.RouteConfiguration;

import java.util.ArrayList;
import java.util.List;

/**
 * Единственное место, где тесты экранов соприкасаются с Karibu-Testing: окружение Vaadin без
 * браузера и сервлет-контейнера (UI, сессия, уведомления, диалоги работают, но JavaScript нет).
 * Поиск компонентов, клики и "ввод пользователя" написаны на стандартном API Vaadin, поэтому если
 * API Karibu в вашей версии отличается, править нужно только startVaadin и stopVaadin.
 */
public final class VaadinTestSupport {

    private VaadinTestSupport() {
    }

    public static void startVaadin() {
        MockVaadin.setup();
        // RouterLink(String, Class) ищет адрес маршрута в реестре: без регистрации SettingsView
        // страница подтверждения email падала бы при создании ссылки "Перейти в настройки"
        RouteConfiguration.forApplicationScope().setAnnotatedRoute(SettingsView.class);
    }

    public static void stopVaadin() {
        MockVaadin.tearDown();
    }

    // ---------- поиск ----------

    public static <T extends Component> List<T> findAll(Component root, Class<T> type) {
        List<T> result = new ArrayList<>();
        collect(root, type, result);
        return result;
    }

    private static <T extends Component> void collect(Component node, Class<T> type, List<T> result) {
        if (type.isInstance(node)) {
            result.add(type.cast(node));
        }
        node.getChildren().forEach(child -> collect(child, type, result));
    }

    /** Компонент, который пользователь реально видит: скрыт ни он сам, ни один из его родителей. */
    public static boolean isShown(Component component) {
        for (Component current = component; current != null; current = current.getParent().orElse(null)) {
            if (!current.isVisible()) {
                return false;
            }
        }
        return true;
    }

    /** Подписанное поле (TextField, EmailField, PasswordField) по тексту подписи. */
    public static <T extends Component & HasLabel> T field(Component root, Class<T> type, String label) {
        List<T> matches = findAll(root, type).stream()
            .filter(field -> label.equals(field.getLabel()))
            .toList();
        if (matches.size() != 1) {
            throw new AssertionError("Ожидалось одно поле «" + label + "», найдено: " + matches.size());
        }
        return matches.get(0);
    }

    public static List<String> shownButtonTexts(Component root) {
        return findAll(root, Button.class).stream()
            .filter(VaadinTestSupport::isShown)
            .map(Button::getText)
            .toList();
    }

    /** Кнопка с точным текстом среди видимых; если такой нет, сообщение перечисляет видимые кнопки. */
    public static Button button(Component root, String text) {
        List<Button> matches = findAll(root, Button.class).stream()
            .filter(VaadinTestSupport::isShown)
            .filter(button -> text.equals(button.getText()))
            .toList();
        if (matches.size() != 1) {
            throw new AssertionError("Ожидалась одна видимая кнопка «" + text + "», найдено: " + matches.size()
                + ". Видимые кнопки: " + shownButtonTexts(root));
        }
        return matches.get(0);
    }

    /** Тексты всех видимых компонентов (заголовки, абзацы, кнопки, ссылки). */
    public static List<String> texts(Component root) {
        List<String> result = new ArrayList<>();
        collectTexts(root, result);
        return result;
    }

    private static void collectTexts(Component node, List<String> result) {
        if (node instanceof HasText hasText && isShown(node)) {
            String text = hasText.getText();
            if (text != null && !text.isBlank()) {
                result.add(text);
            }
        }
        node.getChildren().forEach(child -> collectTexts(child, result));
    }

    public static boolean containsText(Component root, String fragment) {
        return texts(root).stream().anyMatch(text -> text.contains(fragment));
    }

    /** Текст бейджа состояния (Span с темой badge). */
    public static String badgeText(Component root) {
        return findAll(root, Span.class).stream()
            .filter(span -> span.getElement().getThemeList().contains("badge"))
            .map(Span::getText)
            .findFirst()
            .orElseThrow(() -> new AssertionError("Бейдж состояния не найден"));
    }

    // ---------- действия пользователя ----------

    /** Клик как у пользователя: скрытую или недоступную кнопку нажать нельзя. */
    public static void click(Button button) {
        if (!isShown(button)) {
            throw new AssertionError("Кнопка «" + button.getText() + "» скрыта: пользователь не смог бы её нажать");
        }
        if (!button.isEnabled()) {
            throw new AssertionError("Кнопка «" + button.getText() + "» недоступна");
        }
        ComponentUtil.fireEvent(button, new ClickEvent<Button>(button, true, 0, 0, 0, 0, 1, 1, false, false, false, false));
    }

    /**
     * Переключение флажка пользователем. Программный setValue слушатели карточек намеренно
     * игнорируют (isFromClient = false), поэтому после установки значения отправляется
     * событие "от клиента", как это сделал бы браузер.
     */
    public static void userTogglesCheckbox(Checkbox checkbox, boolean value) {
        if (!isShown(checkbox)) {
            throw new AssertionError("Переключатель скрыт: пользователь не смог бы его нажать");
        }
        checkbox.setValue(value);
        ComponentUtil.fireEvent(checkbox,
            new AbstractField.ComponentValueChangeEvent<Checkbox, Boolean>(checkbox, checkbox, !value, true));
    }
}
