package com.microinvent.report.alert;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.microinvent.common.alert.AlertCandidate;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.report.client.AlertSourceClients;
import com.microinvent.report.client.CatalogClient;
import com.microinvent.report.client.NotificationClient;
import com.microinvent.report.client.ProductLookup;
import feign.FeignException;
import feign.Request;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class AlertServiceTest {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Instant NOW = Instant.parse("2026-12-01T03:00:00.700Z"); // 10:00:00.7 giờ VN
    private static final LocalDateTime RUN = LocalDateTime.of(2026, 12, 1, 10, 0, 0);

    AlertSourceClients.Inventory inventory = mock(AlertSourceClients.Inventory.class);
    AlertSourceClients.Sales sales = mock(AlertSourceClients.Sales.class);
    AlertSourceClients.Procurement procurement = mock(AlertSourceClients.Procurement.class);
    AlertSourceClients.Rental rental = mock(AlertSourceClients.Rental.class);
    NotificationClient notifications = mock(NotificationClient.class);
    ProductLookup products = mock(ProductLookup.class);
    AlertStateDao states = mock(AlertStateDao.class);
    AlertSettings settings = mock(AlertSettings.class);
    AlertService service;

    static AlertCandidate lowStock(int productId) {
        return new AlertCandidate("LOW_STOCK", 1, "PRODUCT", productId, productId, "Tồn dưới ngưỡng: {product}",
                "Khả dụng 1", List.of("MANAGER"));
    }

    static AlertCandidate debt(int slipId) {
        return new AlertCandidate("DEBT_OVERDUE", 2, "EXPORT_SLIP", slipId, null, "Công nợ quá hạn", "x",
                List.of("ACCOUNTANT"));
    }

    @BeforeEach
    void setUp() {
        service = new AlertService(inventory, sales, procurement, rental, notifications, products, states, settings,
                new AlertProperties(Duration.ofMinutes(15), 24, 24, 24, 2, Duration.ofMinutes(5)), Clock.fixed(NOW, VN));
        when(settings.load()).thenReturn(new AlertSettings.Values(3, 7, 30));
        when(inventory.alerts(anyInt(), anyInt(), anyInt())).thenReturn(ApiResponse.ok(List.of()));
        when(sales.alerts(anyInt(), anyInt())).thenReturn(ApiResponse.ok(List.of()));
        when(procurement.alerts(anyInt())).thenReturn(ApiResponse.ok(List.of()));
        when(rental.alerts(anyInt())).thenReturn(ApiResponse.ok(List.of()));
        when(states.findBySources(anyCollection())).thenReturn(new HashMap<>());
        when(products.find(any())).thenReturn(Map.of(5, new CatalogClient.Product(5, "SP05", "Chuột", 1)));
        when(notifications.create(any())).thenReturn(ApiResponse.ok(Map.of("created", 2)));
    }

    @Test
    void newAlertIsSentWithProductNameAndThresholdsFromSettings() {
        when(inventory.alerts(24, 3, 24)).thenReturn(ApiResponse.ok(List.of(lowStock(5), lowStock(5))));

        AlertService.RunResult r = service.runForCurrentTenant();

        ArgumentCaptor<NotificationClient.Request> req = ArgumentCaptor.forClass(NotificationClient.Request.class);
        verify(notifications).create(req.capture());
        assertThat(req.getValue().title()).isEqualTo("Tồn dưới ngưỡng: SP05 – Chuột");
        assertThat(req.getValue().warehouseId()).isEqualTo(1);
        assertThat(req.getValue().roles()).containsExactly("MANAGER");
        assertThat(req.getValue().dedupeKey()).isEqualTo(lowStock(5).key() + "@20261201100000#1");
        verify(states).insertPending("inventory", lowStock(5), RUN); // ghi "chưa gửi" trước khi gửi
        verify(states).markSent(lowStock(5).key(), RUN);
        verify(sales).alerts(30, 24);
        verify(rental).alerts(7);
        assertThat(r.sent()).isEqualTo(1);
        assertThat(r.found()).isEqualTo(1); // trùng khóa chỉ tính 1
    }

    @Test
    void knownAlertWithinRepeatWindowIsOnlyTouched() {
        when(inventory.alerts(anyInt(), anyInt(), anyInt())).thenReturn(ApiResponse.ok(List.of(lowStock(5))));
        when(states.findBySources(anyCollection())).thenReturn(Map.of(lowStock(5).key(),
                new AlertStateDao.State(lowStock(5).key(), RUN.minusDays(2), RUN.minusHours(3), 1)));

        service.runForCurrentTenant();

        verify(notifications, never()).create(any());
        verify(states).touch(lowStock(5).key(), RUN);
    }

    @Test
    void knownAlertOlderThanRepeatHoursIsSentAgain() {
        when(inventory.alerts(anyInt(), anyInt(), anyInt())).thenReturn(ApiResponse.ok(List.of(lowStock(5))));
        when(states.findBySources(anyCollection())).thenReturn(Map.of(lowStock(5).key(),
                new AlertStateDao.State(lowStock(5).key(), RUN.minusDays(2), RUN.minusHours(24), 1)));

        service.runForCurrentTenant();

        ArgumentCaptor<NotificationClient.Request> req = ArgumentCaptor.forClass(NotificationClient.Request.class);
        verify(notifications).create(req.capture());
        assertThat(req.getValue().dedupeKey()).isEqualTo(lowStock(5).key() + "@20261129100000#2"); // lần nhắc = khóa mới
        verify(states).markSent(lowStock(5).key(), RUN);
        verify(states, never()).insertPending(any(), any(), any());
    }

    @Test
    void failedSourceIsNotClearedButOthersAre() {
        when(sales.alerts(anyInt(), anyInt())).thenThrow(new RuntimeException("sales down"));

        AlertService.RunResult r = service.runForCurrentTenant();

        assertThat(r.failedSources()).containsExactly("sales");
        verify(states).clearNotSeen("inventory", RUN);
        verify(states).clearNotSeen("procurement", RUN);
        verify(states).clearNotSeen("rental", RUN);
        verify(states, never()).clearNotSeen(eq("sales"), any());
    }

    @Test
    void notificationOutageStopsSendingAndKeepsKnownStates() {
        when(inventory.alerts(anyInt(), anyInt(), anyInt())).thenReturn(ApiResponse.ok(List.of(lowStock(5))));
        when(sales.alerts(anyInt(), anyInt())).thenReturn(ApiResponse.ok(List.of(debt(9))));
        when(states.findBySources(anyCollection())).thenReturn(Map.of(debt(9).key(),
                new AlertStateDao.State(debt(9).key(), RUN.minusDays(3), RUN.minusDays(2), 1)));
        when(notifications.create(any())).thenThrow(feign(503));

        AlertService.RunResult r = service.runForCurrentTenant();

        verify(notifications, times(1)).create(any()); // dừng sau lỗi đầu tiên
        verify(states, never()).markSent(any(), any());
        verify(states).insertPending("inventory", lowStock(5), RUN); // mới → vẫn được ghi "chưa gửi", lượt sau gửi
        verify(states).touch(debt(9).key(), RUN); // đã biết → giữ, không bị xóa
        assertThat(r.sent()).isZero();
    }

    @Test
    void unsentAlertIsRetriedWithSameDedupeKey() {
        // lượt trước ghi "chưa gửi" rồi gửi lỗi / hết giờ chờ → lượt này gửi lại đúng khóa cũ (#1)
        when(sales.alerts(anyInt(), anyInt())).thenReturn(ApiResponse.ok(List.of(debt(9))));
        when(states.findBySources(anyCollection())).thenReturn(Map.of(debt(9).key(),
                new AlertStateDao.State(debt(9).key(), RUN.minusMinutes(15), null, 0)));

        service.runForCurrentTenant();

        ArgumentCaptor<NotificationClient.Request> req = ArgumentCaptor.forClass(NotificationClient.Request.class);
        verify(notifications).create(req.capture());
        assertThat(req.getValue().dedupeKey()).isEqualTo(debt(9).key() + "@20261201094500#1");
        verify(states).markSent(debt(9).key(), RUN);
    }

    @Test
    void rejectedAlertStaysPendingAndOthersAreStillSent() {
        when(sales.alerts(anyInt(), anyInt())).thenReturn(ApiResponse.ok(List.of(debt(9), debt(10))));
        when(notifications.create(any())).thenThrow(feign(400)).thenReturn(ApiResponse.ok(Map.of("created", 1)));

        AlertService.RunResult r = service.runForCurrentTenant();

        verify(notifications, times(2)).create(any()); // 400 không dừng cả lượt
        verify(states, never()).markSent(debt(9).key(), RUN); // không đánh dấu đã gửi → không mất cảnh báo
        verify(states).markSent(debt(10).key(), RUN);
        assertThat(r.sent()).isEqualTo(1);
    }

    @Test
    void stopsWhenSendBudgetIsUsedUp() {
        // mỗi lần gửi tốn 3 phút, ngân sách 5 phút → gửi 2 rồi dừng, phần còn lại để lượt sau
        StepClock clock = new StepClock(NOW, Duration.ofMinutes(3));
        service = new AlertService(inventory, sales, procurement, rental, notifications, products, states, settings,
                new AlertProperties(Duration.ofMinutes(15), 24, 24, 24, 100, Duration.ofMinutes(5)), clock);
        when(sales.alerts(anyInt(), anyInt())).thenReturn(ApiResponse.ok(List.of(debt(1), debt(2), debt(3))));
        when(notifications.create(any())).thenAnswer(inv -> {
            clock.tick();
            return ApiResponse.ok(Map.of("created", 1));
        });

        AlertService.RunResult r = service.runForCurrentTenant();

        assertThat(r.sent()).isEqualTo(2);
        verify(states, never()).markSent(debt(3).key(), RUN);
    }

    @Test
    void alertWithNoRecipientStaysPending() {
        // kho chưa gán ai đúng vai trò: không đánh dấu đã gửi, người được gán sau nhận ở lượt kế tiếp
        when(inventory.alerts(anyInt(), anyInt(), anyInt())).thenReturn(ApiResponse.ok(List.of(lowStock(5))));
        when(notifications.create(any())).thenReturn(ApiResponse.ok(Map.of("created", 0, "recipients", 0)));

        AlertService.RunResult r = service.runForCurrentTenant();

        verify(notifications).create(any());
        verify(states, never()).markSent(any(), any());
        assertThat(r.sent()).isZero();
    }

    @Test
    void resendWhereEveryoneAlreadyHasItIsMarkedSent() {
        when(inventory.alerts(anyInt(), anyInt(), anyInt())).thenReturn(ApiResponse.ok(List.of(lowStock(5))));
        when(notifications.create(any())).thenReturn(ApiResponse.ok(Map.of("created", 0, "recipients", 2)));

        service.runForCurrentTenant();

        verify(states).markSent(lowStock(5).key(), RUN);
    }

    @Test
    void sendsAtMostMaxPerRun() {
        when(sales.alerts(anyInt(), anyInt())).thenReturn(ApiResponse.ok(List.of(debt(1), debt(2), debt(3))));

        AlertService.RunResult r = service.runForCurrentTenant();

        assertThat(r.sent()).isEqualTo(2);
        verify(notifications, times(2)).create(any());
        verify(states, never()).markSent(debt(3).key(), RUN);
        verify(states).insertPending("sales", debt(3), RUN);
    }

    @Test
    void invalidCandidatesAreIgnored() {
        assertThat(AlertService.valid(new AlertCandidate("LOW_STOCK", null, "PRODUCT", 1, 1, "t", null, null)))
                .isFalse();
        assertThat(AlertService.valid(new AlertCandidate(null, 1, "PRODUCT", 1, 1, "t", null, null))).isFalse();
        assertThat(AlertService.valid(lowStock(1))).isTrue();
    }

    @Test
    void unknownProductFallsBackToId() {
        NotificationClient.Request req = AlertService.request(lowStock(77), Map.of(), "k");
        assertThat(req.title()).isEqualTo("Tồn dưới ngưỡng: sản phẩm #77");
        assertThat(req.roles()).containsExactly("MANAGER");
        assertThat(req.dedupeKey()).isEqualTo("k");
    }

    /** Đồng hồ đứng yên, chỉ tiến khi gọi tick(). */
    static final class StepClock extends Clock {
        private Instant now;
        private final Duration step;

        StepClock(Instant start, Duration step) {
            this.now = start;
            this.step = step;
        }

        void tick() {
            now = now.plus(step);
        }

        @Override
        public ZoneId getZone() {
            return VN;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private static FeignException feign(int status) {
        Request request = Request.create(Request.HttpMethod.POST, "/internal/notifications", Map.of(), null,
                StandardCharsets.UTF_8, null);
        return FeignException.errorStatus("create", feign.Response.builder().status(status).reason("x")
                .request(request).headers(Map.of()).build());
    }
}
