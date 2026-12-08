package com.monitoring.webui.e2e;

import com.microsoft.playwright.Page;
import org.junit.jupiter.api.extension.AfterTestExecutionCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.function.Supplier;

/**
 * При падении теста сохраняет скриншот страницы. Вызывается сразу после теста и ДО методов
 * @AfterEach: к этому моменту браузерный контекст ещё не закрыт.
 */
final class FailureArtifacts implements AfterTestExecutionCallback {

    private static final Path DIRECTORY = Paths.get("target", "e2e-artifacts");

    private final Supplier<Page> page;

    FailureArtifacts(Supplier<Page> page) {
        this.page = page;
    }

    @Override
    public void afterTestExecution(ExtensionContext context) {
        if (context.getExecutionException().isEmpty() || page.get() == null) {
            return;
        }
        String name = context.getRequiredTestClass().getSimpleName() + "-"
            + context.getRequiredTestMethod().getName() + ".png";
        try {
            Files.createDirectories(DIRECTORY);
            page.get().screenshot(new Page.ScreenshotOptions().setPath(DIRECTORY.resolve(name)).setFullPage(true));
            System.out.println("Скриншот упавшего теста: " + DIRECTORY.resolve(name).toAbsolutePath());
        } catch (Exception e) {
            // Скриншот вторичен: его сбой не должен заслонять настоящую причину падения теста
            System.out.println("Не удалось сохранить скриншот: " + e.getMessage());
        }
    }
}
