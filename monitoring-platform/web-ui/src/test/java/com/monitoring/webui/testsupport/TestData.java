package com.monitoring.webui.testsupport;

import com.monitoring.webui.client.dto.ChannelDto;
import com.monitoring.webui.client.dto.MonitorDto;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;

public final class TestData {

    private TestData() {
    }

    public static ChannelDto channel(String type, boolean enabled, String status, String statusReason, String hint) {
        return new ChannelDto(type, enabled, status, statusReason,
            enabled && "ACTIVE".equals(status), hint, Instant.parse("2026-01-01T00:00:00Z"));
    }

    public static MonitorDto monitor(String type, String target, String status) {
        return new MonitorDto(UUID.randomUUID(), type, target, 300, true, status,
            OffsetDateTime.parse("2026-01-01T10:00:00Z"), OffsetDateTime.parse("2025-12-01T10:00:00Z"));
    }
}
