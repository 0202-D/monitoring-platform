package com.monitoring.webui.client.dto;

import java.util.List;

/** Страница истории; nextCursor пуст на последней странице. */
public record DeliveryHistoryPageDto(List<DeliveryHistoryItemDto> items, Long nextCursor) {
}
