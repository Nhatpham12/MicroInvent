package com.microinvent.inventory.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.microinvent.common.context.TenantContext;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.inventory.client.SettingsClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class TransferOverdueSettingsTest {

    private final SettingsClient client = mock(SettingsClient.class);
    private Instant now = Instant.parse("2026-12-01T03:00:00Z");
    private final Clock clock = new Clock() {
        @Override
        public ZoneId getZone() {
            return ZoneId.of("Asia/Ho_Chi_Minh");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    };
    private final TransferOverdueSettings settings = new TransferOverdueSettings(client, clock, 3);

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void readsFromIdentityAndCachesPerTenant() {
        when(client.all()).thenReturn(ApiResponse.ok(Map.of("TRANSFER_OVERDUE_DAYS", "7")));
        TenantContext.set("a");
        assertThat(settings.days()).isEqualTo(7);
        assertThat(settings.days()).isEqualTo(7);
        verify(client, times(1)).all();

        TenantContext.set("b");
        assertThat(settings.days()).isEqualTo(7);
        verify(client, times(2)).all();

        when(client.all()).thenReturn(ApiResponse.ok(Map.of("TRANSFER_OVERDUE_DAYS", "10")));
        now = now.plus(Duration.ofMinutes(TransferOverdueSettings.CACHE_MINUTES));
        assertThat(settings.days()).isEqualTo(10);
    }

    @Test
    void identityDownKeepsLastValueElseDefault() {
        TenantContext.set("a");
        doThrow(new RuntimeException("down")).when(client).all();
        assertThat(settings.days()).isEqualTo(3);
        // lỗi giữ RETRY_SECONDS: không gọi lại identity ở mỗi request
        assertThat(settings.days()).isEqualTo(3);
        verify(client, times(1)).all();

        // identity trả lời lại: sau RETRY_SECONDS (không phải 5 phút) đã đọc được giá trị thật
        doReturn(ApiResponse.ok(Map.of("TRANSFER_OVERDUE_DAYS", "9"))).when(client).all();
        now = now.plus(Duration.ofSeconds(TransferOverdueSettings.RETRY_SECONDS));
        assertThat(settings.days()).isEqualTo(9);

        doThrow(new RuntimeException("down")).when(client).all();
        now = now.plus(Duration.ofMinutes(TransferOverdueSettings.CACHE_MINUTES));
        assertThat(settings.days()).isEqualTo(9);
        assertThat(settings.days()).isEqualTo(9);
        verify(client, times(3)).all();
    }

    @Test
    void invalidValueFallsBackToDefault() {
        assertThat(settings.parse(null)).isEqualTo(3);
        assertThat(settings.parse("abc")).isEqualTo(3);
        assertThat(settings.parse("0")).isEqualTo(3);
        assertThat(settings.parse("366")).isEqualTo(3);
        assertThat(settings.parse(" 14 ")).isEqualTo(14);
        when(client.all()).thenReturn(ApiResponse.ok(Map.of()));
        assertThat(settings.days()).isEqualTo(3);
    }
}
