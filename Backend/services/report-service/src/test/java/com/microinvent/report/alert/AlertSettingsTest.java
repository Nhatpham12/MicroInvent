package com.microinvent.report.alert;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;

import com.microinvent.common.web.ApiResponse;
import com.microinvent.report.client.SettingsClient;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AlertSettingsTest {

    @Test
    void readsSettingsAndFallsBackToLastKnownThenDefaults() {
        SettingsClient client = mock(SettingsClient.class);
        AlertSettings settings = new AlertSettings(client);
        doThrow(new RuntimeException("down")).when(client).all();
        assertThat(settings.load()).isEqualTo(new AlertSettings.Values(3, 7, 30));

        doReturn(ApiResponse.ok(Map.of("TRANSFER_OVERDUE_DAYS", "5", "RENT_DUE_WARNING_DAYS", " 2 ",
                "DEBT_OVERDUE_DAYS", "abc"))).when(client).all();
        assertThat(settings.load()).isEqualTo(new AlertSettings.Values(5, 2, 30));

        doThrow(new RuntimeException("down")).when(client).all();
        assertThat(settings.load()).isEqualTo(new AlertSettings.Values(5, 2, 30));
    }

    @Test
    void outOfRangeUsesDefault() {
        assertThat(AlertSettings.days(Map.of("K", "0"), "K", 3, 1, 365)).isEqualTo(3);
        assertThat(AlertSettings.days(Map.of("K", "0"), "K", 7, 0, 365)).isZero();
        assertThat(AlertSettings.days(Map.of(), "K", 30, 1, 3650)).isEqualTo(30);
    }
}
