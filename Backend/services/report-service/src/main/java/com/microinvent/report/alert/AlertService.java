package com.microinvent.report.alert;

import com.microinvent.common.alert.AlertCandidate;
import com.microinvent.common.web.ApiResponse;
import com.microinvent.report.client.AlertSourceClients;
import com.microinvent.report.client.CatalogClient;
import com.microinvent.report.client.NotificationClient;
import com.microinvent.report.client.ProductLookup;
import feign.FeignException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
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
 * <li>Chống trùng theo {@link AlertCandidate#key()} với bảng alert_states: chỉ gửi cảnh báo mới (hoặc lượt trước
 * chưa gửi được), còn tồn tại quá {@code repeatHours} giờ thì nhắc lại. Trạng thái ghi trước khi gửi; mỗi lần gửi
 * mang dedupeKey nên notification-service không tạo trùng khi report-service gửi lại sau lỗi hết thời gian chờ.</li>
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
        List<Pending> toSend = new ArrayList<>();
        int total = 0;
        for (Map.Entry<String, Map<String, AlertCandidate>> src : found.entrySet()) {
            for (AlertCandidate c : src.getValue().values()) {
                total++;
                AlertStateDao.State st = known.get(c.key());
                if (st == null) {
                    // ghi "chưa gửi" trước: gửi lỗi / hết giờ chờ thì lượt sau gửi lại với cùng khóa chống trùng
                    states.insertPending(src.getKey(), c, runStart);
                    st = new AlertStateDao.State(c.key(), runStart, null, 0);
                } else {
                    states.touch(c.key(), runStart);
                }
                if (st.lastSentAt() == null || !st.lastSentAt().isAfter(repeatBefore)) {
                    toSend.add(new Pending(c, dedupeKey(st)));
                }
            }
        }

        Map<Integer, CatalogClient.Product> names = products.find(toSend.stream()
                .map(p -> p.candidate().productId()).filter(java.util.Objects::nonNull).toList());
        Instant deadline = clock.instant().plus(props.sendBudget());
        int sent = 0;
        int noRecipient = 0;
        for (Pending p : toSend) {
            if (sent >= props.maxPerRun() || clock.instant().isAfter(deadline)) {
                break; // phần còn lại vẫn ở trạng thái "chưa gửi", lượt sau gửi tiếp
            }
            AlertCandidate c = p.candidate();
            try {
                ApiResponse<Map<String, Integer>> res = notifications.create(request(c, names, p.dedupeKey()));
                if (noRecipients(res)) {
                    // kho chưa có ai đúng vai trò: giữ "chưa gửi" để người được gán sau nhận ở lượt kế tiếp
                    noRecipient++;
                    continue;
                }
                states.markSent(c.key(), runStart);
                sent++;
            } catch (FeignException ex) {
                int status = ex.status();
                if (status == 400 || status == 409 || status == 422) {
                    // dữ liệu của riêng cảnh báo này bị từ chối: giữ "chưa gửi" (không mất), gửi tiếp cảnh báo khác
                    log.error("notification-service từ chối cảnh báo {} ({}), lượt sau thử lại: {}", c.key(), status,
                            ex.contentUTF8());
                    continue;
                }
                // 401/403/404 (sai cấu hình), 5xx, hết thời gian chờ: dừng lượt này, lượt sau gửi lại cùng khóa
                log.warn("notification-service lỗi ({}), dừng gửi lượt này: {}", status, ex.toString());
                break;
            } catch (RuntimeException ex) {
                log.warn("notification-service lỗi, dừng gửi lượt này: {}", ex.toString());
                break;
            }
        }

        if (noRecipient > 0) {
            log.info("{} cảnh báo chưa có người nhận (kho chưa gán người đúng vai trò), lượt sau gửi lại", noRecipient);
        }
        int cleared = 0;
        for (String source : found.keySet()) {
            cleared += states.clearNotSeen(source, runStart);
        }
        return new RunResult(total, sent, cleared, failed);
    }

    /** notification-service báo không có người nhận nào khớp. Bản cũ không trả "recipients" → coi như đã gửi. */
    static boolean noRecipients(ApiResponse<Map<String, Integer>> res) {
        Integer n = res == null || res.data() == null ? null : res.data().get("recipients");
        return n != null && n == 0;
    }

    static boolean valid(AlertCandidate c) {
        return c != null && c.type() != null && c.title() != null && c.warehouseId() != null && c.warehouseId() > 0;
    }

    private record Pending(AlertCandidate candidate, String dedupeKey) {
    }

    private static final DateTimeFormatter KEY_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    /**
     * Khóa chống trùng của lần gửi sắp tới: cùng một lần xuất hiện (first_seen_at) và cùng lần gửi thứ n thì giống
     * nhau, nên gửi lại sau khi hết thời gian chờ không tạo thêm thông báo; lần nhắc lại sau 24 giờ là khóa mới.
     */
    static String dedupeKey(AlertStateDao.State st) {
        return st.key() + "@" + st.firstSeenAt().format(KEY_TIME) + "#" + (st.sendCount() + 1);
    }

    static NotificationClient.Request request(AlertCandidate c, Map<Integer, CatalogClient.Product> names,
            String dedupeKey) {
        String product = null;
        if (c.productId() != null) {
            CatalogClient.Product p = names.get(c.productId());
            product = p == null ? "sản phẩm #" + c.productId() : p.code() + " – " + p.name();
        }
        return new NotificationClient.Request(c.warehouseId(), c.type(), truncate(fill(c.title(), product), 255),
                fill(c.message(), product), c.refType(), c.refId(),
                c.roles() == null || c.roles().isEmpty() ? null : c.roles(), dedupeKey);
    }

    private static String fill(String text, String product) {
        return text == null || product == null ? text : text.replace(AlertCandidate.PRODUCT_PLACEHOLDER, product);
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
