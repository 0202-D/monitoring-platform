package com.monitoring.webui.views;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Проверка адреса в форме даёт быструю обратную связь. Источником истины остаётся
 * MonitorTargetValidator в core-api: клиентская проверка намеренно чуть мягче.
 */
class TargetUrlValidatorTest {

    // ---------- HTTP ----------

    @ParameterizedTest
    @ValueSource(strings = {"https://example.com", "http://example.com/path?x=1", "HTTPS://EXAMPLE.COM",
        "http://localhost:8080/health"})
    void acceptsValidHttpUrls(String url) {
        assertThat(TargetUrlValidator.validate("HTTP", url)).isNull();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "example.com | должен начинаться с http:// или https://",
        "ftp://example.com | должен начинаться с http:// или https://",
        "https://http://example.com | не указана ли схема дважды",
        "http:///path | не найден хост",
        "https:// | указан некорректно"
    })
    void rejectsInvalidHttpUrls(String url, String expectedMessagePart) {
        assertThat(TargetUrlValidator.validate("HTTP", url)).contains(expectedMessagePart);
    }

    @Test
    void rejectsWhitespaceInHttpUrl() {
        // Причина реальной жалобы пользователя: пробел в начале адреса
        assertThat(TargetUrlValidator.validate("HTTP", " https://example.com")).contains("пробелов");
        assertThat(TargetUrlValidator.validate("HTTP", "https://exa mple.com")).contains("пробелов");
    }

    // ---------- общее ----------

    @Test
    void rejectsEmptyAddressForEveryType() {
        for (String type : new String[]{"HTTP", "SSL", "DNS"}) {
            assertThat(TargetUrlValidator.validate(type, "")).as(type).contains("Укажите URL или хост");
        }
    }

    // ---------- SSL ----------

    @ParameterizedTest
    @ValueSource(strings = {"example.com", "https://example.com", "example.com/path"})
    void acceptsValidSslTargets(String target) {
        assertThat(TargetUrlValidator.validate("SSL", target)).isNull();
    }

    @Test
    void rejectsWhitespaceInSslTarget() {
        assertThat(TargetUrlValidator.validate("SSL", "exa mple.com")).contains("пробелов");
    }

    // ---------- DNS: пробелы значимы ----------

    @ParameterizedTest
    @ValueSource(strings = {
        "example.com",
        "Example.COM.",
        "example.com mx",
        "example.com MX mail.example.com",
        "example.com A 93.184.216.34",
        "_dmarc.example.com TXT v=DMARC1; p=none"
    })
    void acceptsValidDnsTargetsIncludingSpacesBetweenParts(String target) {
        assertThat(TargetUrlValidator.validate("DNS", target)).isNull();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "localhost | Укажите доменное имя",
        "example.com SRV | Тип DNS-записи должен быть одним из",
        "-bad.example.com | Некорректное доменное имя",
        "a..example.com | Некорректное доменное имя",
        "http://example.com | Некорректное доменное имя",
        "example.com A not-an-ip | Для записи A ожидается IPv4-адрес",
        "example.com A 999.1.1.1 | Для записи A ожидается IPv4-адрес"
    })
    void rejectsInvalidDnsTargets(String target, String expectedMessagePart) {
        assertThat(TargetUrlValidator.validate("DNS", target)).contains(expectedMessagePart);
    }
}
