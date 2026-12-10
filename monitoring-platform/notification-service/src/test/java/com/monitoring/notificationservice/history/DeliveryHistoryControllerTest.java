package com.monitoring.notificationservice.history;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DeliveryHistoryControllerTest {

    private static final UUID USER_ID = UUID.fromString("e754da5a-9fb3-47e2-b1f3-68d6163ecc45");
    private static final Jwt JWT = Jwt.withTokenValue("token").header("alg", "none").subject(USER_ID.toString()).build();
    private static final DeliveryHistoryService.Page EMPTY = new DeliveryHistoryService.Page(List.of(), null);

    private DeliveryHistoryService service;
    private DeliveryHistoryController controller;

    @BeforeEach
    void setUp() {
        service = mock(DeliveryHistoryService.class);
        when(service.history(any(), any(), any(), any(), anyInt())).thenReturn(EMPTY);
        controller = new DeliveryHistoryController(service);
    }

    @Test
    void usesTheUserFromTheTokenNotFromTheRequest() {
        controller.history(JWT, null, null, null, 20);

        verify(service).history(USER_ID, null, null, null, 20);
    }

    @Test
    void returnsWhatTheServiceReturned() {
        assertThat(controller.history(JWT, null, null, null, 20)).isSameAs(EMPTY);
    }

    @Test
    void filtersAreCaseInsensitiveAndPassedInCanonicalForm() {
        controller.history(JWT, "failed", " email ", 55L, 20);

        verify(service).history(USER_ID, "FAILED", "EMAIL", 55L, 20);
    }

    @Test
    void blankFiltersMeanNoFilter() {
        controller.history(JWT, "", "  ", null, 20);

        verify(service).history(USER_ID, null, null, null, 20);
    }

    @Test
    void tooLargeLimitIsReducedNotRejected() {
        controller.history(JWT, null, null, null, 100_000);

        verify(service).history(USER_ID, null, null, null, 100);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -5})
    void nonPositiveLimitIsRaisedToOne(int limit) {
        controller.history(JWT, null, null, null, limit);

        verify(service).history(USER_ID, null, null, null, 1);
    }

    @Test
    void unknownStatusIsRejectedWithAnExplanation() {
        assertThatThrownBy(() -> controller.history(JWT, "DONE", null, null, 20))
            .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                assertThat(e.getReason()).isEqualTo("Неизвестный статус доставки");
            });
        verify(service, never()).history(any(), any(), any(), any(), anyInt());
    }

    @Test
    void unknownChannelIsRejectedWithAnExplanation() {
        assertThatThrownBy(() -> controller.history(JWT, null, "SMS", null, 20))
            .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                assertThat(e.getReason()).isEqualTo("Неизвестный канал");
            });
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1})
    void nonPositiveCursorIsRejected(long cursor) {
        assertThatThrownBy(() -> controller.history(JWT, null, null, cursor, 20))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }
}
