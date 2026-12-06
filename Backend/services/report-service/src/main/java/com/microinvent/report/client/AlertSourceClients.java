package com.microinvent.report.client;

import com.microinvent.common.alert.AlertCandidate;
import com.microinvent.common.web.ApiResponse;
import java.util.List;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** Các service nguồn cảnh báo (T35) – mỗi service tự phát hiện, trả {@code GET /internal/alerts}. */
public final class AlertSourceClients {

    private AlertSourceClients() {
    }

    @FeignClient(name = "inventory-service", contextId = "reportInventoryAlerts",
            url = "${microinvent.clients.inventory-url:}", path = "/internal/alerts")
    public interface Inventory {
        @GetMapping
        ApiResponse<List<AlertCandidate>> alerts(@RequestParam("holdWithinHours") int holdWithinHours,
                @RequestParam("transferOverdueDays") int transferOverdueDays,
                @RequestParam("pendingHours") int pendingHours);
    }

    @FeignClient(name = "sales-service", contextId = "reportSalesAlerts",
            url = "${microinvent.clients.sales-url:}", path = "/internal/alerts")
    public interface Sales {
        @GetMapping
        ApiResponse<List<AlertCandidate>> alerts(@RequestParam("debtOverdueDays") int debtOverdueDays,
                @RequestParam("pendingHours") int pendingHours);
    }

    @FeignClient(name = "procurement-service", contextId = "reportProcurementAlerts",
            url = "${microinvent.clients.procurement-url:}", path = "/internal/alerts")
    public interface Procurement {
        @GetMapping
        ApiResponse<List<AlertCandidate>> alerts(@RequestParam("pendingHours") int pendingHours);
    }

    @FeignClient(name = "rental-service", contextId = "reportRentalAlerts",
            url = "${microinvent.clients.rental-url:}", path = "/internal/alerts")
    public interface Rental {
        @GetMapping
        ApiResponse<List<AlertCandidate>> alerts(@RequestParam("dueWarningDays") int dueWarningDays);
    }
}
