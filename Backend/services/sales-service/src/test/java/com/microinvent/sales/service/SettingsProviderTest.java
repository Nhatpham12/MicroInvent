package com.microinvent.sales.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.microinvent.common.web.ApiResponse;
import com.microinvent.sales.client.SettingsClient;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SettingsProviderTest {

    @Test
    void readsSettingCachesAndFallsBack() {
        SettingsClient client = mock(SettingsClient.class);
        when(client.all()).thenReturn(ApiResponse.ok(Map.of("DEBT_OVERDUE_DAYS", "45")));
        SettingsProvider provider = new SettingsProvider(client,
                Clock.fixed(Instant.parse("2026-11-28T03:00:00Z"), ZoneOffset.UTC));

        assertThat(provider.debtOverdueDays()).isEqualTo(45);
        assertThat(provider.debtOverdueDays()).isEqualTo(45);
        verify(client, times(1)).all();
    }

    @Test
    void identityDownOrBadValueUsesDefault() {
        SettingsClient down = mock(SettingsClient.class);
        when(down.all()).thenThrow(new IllegalStateException("refused"));
        assertThat(new SettingsProvider(down).debtOverdueDays()).isEqualTo(SettingsProvider.DEFAULT_OVERDUE_DAYS);

        SettingsClient bad = mock(SettingsClient.class);
        when(bad.all()).thenReturn(ApiResponse.ok(Map.of("DEBT_OVERDUE_DAYS", "0")));
        assertThat(new SettingsProvider(bad).debtOverdueDays()).isEqualTo(SettingsProvider.DEFAULT_OVERDUE_DAYS);
    }
}
