package com.microinvent.report.alert;

import com.microinvent.common.alert.AlertCandidate;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.report.client.AlertSourceClients;
import com.microinvent.report.client.CatalogClient;
import com.microinvent.report.client.NotificationClient;
import com.microinvent.report.client.ProductLookup;
import feign.FeignException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Một lượt quét cảnh báo cho tenant hiện tại (T35, SRS 3.9):
 * <ol>
 * <li>Hỏi từng service nguồn {@code GET /internal/alerts} (service lỗi thì bỏ qua nguồn đó lượt này).</li>
 * <li>Chống trùng theo {@link AlertCandidate#key()} với bảng alert_states: chỉ gửi cảnh báo mới, hoặc còn tồn tại
 * quá {@code repeatHours} giờ thì nhắc lại.</li>
 * <li>Gửi cho người dùng của kho (lọc theo vai trò) qua notification-service – đúng phạm vi kho được gán.</li>
 * <li>Nguồn quét thành công mà không còn báo một cảnh báo → xóa trạng thái để lần sau xảy ra lại thì gửi lại.</li>
 * </ol>
 */
@Service
public class AlertService {

    private static final Logger log = LoggerFactory.getLogger(AlertService.class);

    public record RunResult(int found, int sent, int cleared, List<String> failedSources) {
    }

    private final AlertSourceClients.Inventory inventory;
    private final AlertSourceClients.Sales sales;
    private final AlertSourceClients.Procurement procurement;
    private final AlertSourceClients.Rental rental;
    private final NotificationClient notifications;
    private final ProductLookup products;
    private final AlertStateDao states;
    private final AlertSettings settings;
    private final AlertProperties props;
    private final Clock clock;

    public AlertService(AlertSourceClients.Inventory inventory, AlertSourceClients.Sales sales,
            AlertSourceClients.Procurement procurement, AlertSourceClients.Rental rental,
            NotificationClient notifications, ProductLookup products, AlertStateDao states, AlertSettings settings,
            AlertProperties props, Clock clock) {
        this.inventory = inventory;
        this.sales = sales;
        this.procurement = procurement;
        this.rental = rental;
        this.notifications = notifications;
        this.products = products;
        this.states = states;
        this.settings = settings;
        this.props = props;
        this.clock = clock;
    }

    public RunResult runForCurrentTenant() {
        // DATETIME không lưu phần lẻ giây (MySQL làm tròn) → cắt về giây để so sánh last_seen_at < runStart đúng
        LocalDateTime runStart = LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS);
        AlertSettings.Values s = settings.load();
        Map<String, Supplier<ApiResponse<List<AlertCandidate>>>> sources = new LinkedHashMap<>();
        sources.put("inventory", () -> inventory.alerts(props.holdWithinHours(), s.transferOverdueDays(),
                props.pendingHours()));
        sources.put("sales", () -> sales.alerts(s.debtOverdueDays(), props.pendingHours()));
        sources.put("procurement", () -> procurement.alerts(props.pendingHours()));
        sources.put("rental", () -> rental.alerts(s.rentDueWarningDays()));

        // source -> (key -> candidate); trùng khóa trong cùng nguồn chỉ giữ 1
        Map<String, Map<String, AlertCandidate>> found = new LinkedHashMap<>();
        List<String> failed = new ArrayList<>();
        sources.forEach((name, call) -> {
            try {
                ApiResponse<List<AlertCandidate>> res = call.get();
                Map<String, AlertCandidate> byKey = new LinkedHashMap<>();
                if (res != null && res.data() != null) {
                    for (AlertCandidate c : res.data()) {
                        if (valid(c)) {
                            byKey.putIfAbsent(c.key(), c);
                        }
                    }
                }
                found.put(name, byKey);
            } catch (RuntimeException ex) {
                log.warn("Bỏ qua nguồn cảnh báo {} lượt này: {}", name, ex.toString());
                failed.add(name);
            }
        });

        Map<String, AlertStateDao.State> known = states.findBySources(found.keySet());
        LocalDateTime repeatBefore = runStart.minusHours(props.repeatHours());
        List<Map.Entry<String, AlertCandidate>> toSend = new ArrayList<>();
        int total = 0;
        for (Map.Entry<String, Map<String, AlertCandidate>> src : found.entrySet()) {
            for (AlertCandidate c : src.getValue().values()) {
                total++;
                AlertStateDao.State st = known.get(c.key());
                if (st == null || !st.lastSentAt().isAfter(repeatBefore)) {
                    toSend.add(Map.entry(src.getKey(), c));
                } else {
                    states.touch(c.key(), runStart);
                }
            }
        }

        Map<Integer, CatalogClient.Product> names = products.find(toSend.stream()
                .map(e -> e.getValue().productId()).filter(java.util.Objects::nonNull).toList());
        int sent = 0;
        boolean notificationDown = false;
        for (Map.Entry<String, AlertCandidate> e : toSend) {
            AlertCandidate c = e.getValue();
            boolean deferred = notificationDown || sent >= props.maxPerRun();
            if (!deferred) {
                try {
                    notifications.create(request(c, names));
                    states.markSent(e.getKey(), c, runStart);
                    sent++;
                    continue;
                } catch (FeignException ex) {
                    if (ex.status() >= 400 && ex.status() < 500) {
                        // dữ liệu cảnh báo bị từ chối (kho không tồn tại...): ghi như đã gửi để không thử lại mãi
                        log.warn("notification-service từ chối cảnh báo {}: {}", c.key(), ex.toString());
                        states.markSent(e.getKey(), c, runStart);
                        continue;
                    }
                    log.warn("notification-service lỗi, dừng gửi lượt này: {}", ex.toString());
                    notificationDown = true;
                } catch (RuntimeException ex) {
                    log.warn("notification-service lỗi, dừng gửi lượt này: {}", ex.toString());
                    notificationDown = true;
                }
            }
            // chưa gửi được: cảnh báo đã biết thì giữ trạng thái (không bị xóa), cảnh báo mới thì gửi ở lượt sau
            if (known.containsKey(c.key())) {
                states.touch(c.key(), runStart);
            }
        }

        int cleared = 0;
        for (String source : found.keySet()) {
            cleared += states.clearNotSeen(source, runStart);
        }
        return new RunResult(total, sent, cleared, failed);
    }

    static boolean valid(AlertCandidate c) {
        return c != null && c.type() != null && c.title() != null && c.warehouseId() != null && c.warehouseId() > 0;
    }

    static NotificationClient.Request request(AlertCandidate c, Map<Integer, CatalogClient.Product> names) {
        String product = null;
        if (c.productId() != null) {
            CatalogClient.Product p = names.get(c.productId());
            product = p == null ? "sản phẩm #" + c.productId() : p.code() + " – " + p.name();
        }
        return new NotificationClient.Request(c.warehouseId(), c.type(), truncate(fill(c.title(), product), 255),
                fill(c.message(), product), c.refType(), c.refId(),
                c.roles() == null || c.roles().isEmpty() ? null : c.roles());
    }

    private static String fill(String text, String product) {
        return text == null || product == null ? text : text.replace(AlertCandidate.PRODUCT_PLACEHOLDER, product);
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
