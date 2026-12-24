package com.monitoring.apigateway.filter;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CorrelationIdUnitTest {

    @Test
    void generatesUuidWhenHeaderIsAbsent() {
        String id = CorrelationIdFilter.validatedOrGenerated(null);
        assertThat(id).matches("^[0-9a-f-]{36}$");
    }

    @Test
    void preservesValidHeader() {
        assertThat(CorrelationIdFilter.validatedOrGenerated("corr_123.A-9"))
            .isEqualTo("corr_123.A-9");
    }

    @Test
    void replacesHeaderWithInvalidCharacters() {
        assertThat(CorrelationIdFilter.validatedOrGenerated("bad id!"))
            .matches("^[A-Za-z0-9._-]{1,128}$")
            .isNotEqualTo("bad id!");
    }

    @Test
    void replacesHeaderLongerThan128Characters() {
        String invalid = "x".repeat(129);
        assertThat(CorrelationIdFilter.validatedOrGenerated(invalid))
            .matches("^[A-Za-z0-9._-]{1,128}$")
            .isNotEqualTo(invalid);
    }
}
