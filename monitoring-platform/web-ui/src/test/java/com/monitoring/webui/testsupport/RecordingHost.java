package com.monitoring.webui.testsupport;

import com.monitoring.webui.client.NotificationApiClient;
import com.monitoring.webui.views.channels.CardHost;

import java.util.ArrayList;
import java.util.List;

import static org.mockito.Mockito.mock;

/** Подставная страница для карточек каналов: запоминает уведомления и обновления, API подменено. */
public class RecordingHost implements CardHost {

    public final NotificationApiClient api = mock(NotificationApiClient.class);
    public final List<String> successes = new ArrayList<>();
    public final List<String> errors = new ArrayList<>();
    public int refreshCount;

    @Override
    public NotificationApiClient api() {
        return api;
    }

    @Override
    public void refresh() {
        refreshCount++;
    }

    @Override
    public void success(String message) {
        successes.add(message);
    }

    @Override
    public void error(String message) {
        errors.add(message);
    }
}
