package com.microinvent.report.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.microinvent.common.web.ApiResponse;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Nguồn dữ liệu của API báo cáo / dashboard (T45) ở các service khác – chỉ đọc. Tham số {@code warehouseIds} là phạm
 * vi kho report-service đã tính theo người xem; null = mọi kho.
 */
public final class ReportSourceClients {

    private ReportSourceClients() {
    }

    @FeignClient(name = "inventory-service", contextId = "reportInventorySource",
            url = "${microinvent.clients.inventory-url:}", path = "/internal/report")
    public interface Inventory {

        @GetMapping("/warehouses")
        ApiResponse<List<Warehouse>> warehouses();

        @GetMapping("/transfers")
        ApiResponse<List<TransferReport>> transfers(@RequestParam(value = "warehouseIds", required = false)
                List<Integer> warehouseIds,
                @RequestParam(value = "from", required = false) String from,
                @RequestParam(value = "to", required = false) String to,
                @RequestParam(value = "fromWarehouseId", required = false) Integer fromWarehouseId,
                @RequestParam(value = "toWarehouseId", required = false) Integer toWarehouseId,
                @RequestParam(value = "statuses", required = false) List<String> statuses,
                @RequestParam(value = "productId", required = false) Integer productId,
                @RequestParam(value = "overdueDays", required = false) Integer overdueDays,
                @RequestParam("limit") int limit);

        @GetMapping("/transfer-counts")
        ApiResponse<TransferCounts> transferCounts(@RequestParam(value = "warehouseIds", required = false)
                List<Integer> warehouseIds);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Warehouse(Integer id, String code, String name, String type, String status, String color) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Transfer(Integer id, String code, String status, Integer fromWarehouseId, Integer toWarehouseId,
            LocalDateTime createdAt, LocalDateTime shippedAt, LocalDate expectedDate, LocalDateTime receivedAt,
            BigDecimal totalValue) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TransferItem(Integer transferId, Integer productId, String productCode, String productName,
            int qtySent, Integer qtyReceived) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TransferReport(Transfer transfer, boolean overdue, List<TransferItem> items) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TransferCounts(int incomingTransfers, int incomingQty, int pendingApproval) {
    }

    @FeignClient(name = "sales-service", contextId = "reportSalesSource",
            url = "${microinvent.clients.sales-url:}", path = "/internal/debts")
    public interface Sales {

        @GetMapping("/receivable-summary")
        ApiResponse<ReceivableSummary> receivableSummary(@RequestParam(value = "warehouseIds", required = false)
                List<Integer> warehouseIds, @RequestParam(value = "overdueDays", required = false) Integer overdueDays,
                @RequestParam("limit") int limit);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CustomerDebt(Integer customerId, String customerCode, String customerName, String phone,
            int slipCount, BigDecimal totalAmount, BigDecimal paidAmount, BigDecimal outstanding,
            BigDecimal depositRemaining, BigDecimal netOutstanding, BigDecimal overdueAmount, int overdueSlipCount,
            LocalDate oldestExportDate) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OverdueSlip(Integer slipId, String slipCode, Integer warehouseId, Integer customerId,
            String customerCode, String customerName, String phone, LocalDateTime exportDate, LocalDate dueDate,
            long daysSinceExport, long daysOverdue, BigDecimal totalAmount, BigDecimal paidAmount,
            BigDecimal outstanding) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ReceivableSummary(int overdueDays, int customerCount, int slipCount, BigDecimal totalAmount,
            BigDecimal paidAmount, BigDecimal outstanding, BigDecimal depositRemaining, BigDecimal netOutstanding,
            BigDecimal overdueAmount, int overdueSlipCount, int overdueCustomerCount, List<CustomerDebt> topCustomers,
            List<OverdueSlip> overdueSlips) {
    }

    @FeignClient(name = "rental-service", contextId = "reportRentalSource",
            url = "${microinvent.clients.rental-url:}", path = "/internal/rentals")
    public interface Rental {

        @GetMapping("/report")
        ApiResponse<List<RentalContract>> report(@RequestParam(value = "warehouseIds", required = false)
                List<Integer> warehouseIds, @RequestParam(value = "rentalType", required = false) String rentalType,
                @RequestParam(value = "state", required = false) String state,
                @RequestParam("unpaidOnly") boolean unpaidOnly,
                @RequestParam(value = "from", required = false) String from,
                @RequestParam(value = "to", required = false) String to,
                @RequestParam(value = "returnedFrom", required = false) String returnedFrom,
                @RequestParam("limit") int limit);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RentalItem(Integer productId, String productCode, String productName, int qty, int returnedQty,
            BigDecimal dailyRate) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RentalContract(Integer id, String code, String rentalType, Integer warehouseId, Integer customerId,
            String customerName, LocalDate startDate, LocalDate dueDate, String status, String state,
            long overdueDays, BigDecimal depositAmount, BigDecimal totalRent, BigDecimal penaltyAmount,
            BigDecimal paidAmount, BigDecimal outstanding, String paymentStatus, List<RentalItem> items) {
    }

    @FeignClient(name = "catalog-service", contextId = "reportCatalogPartners",
            url = "${microinvent.clients.catalog-url:}", path = "/internal/partners")
    public interface CatalogPartners {

        @PostMapping("/batch")
        ApiResponse<Partners> partners(@RequestBody PartnerIds req);
    }

    public record PartnerIds(List<Integer> supplierIds, List<Integer> customerIds) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Partners(List<Partner> suppliers, List<Partner> customers) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Partner(Integer id, String code, String name) {
    }

    @FeignClient(name = "identity-service", contextId = "reportIdentityUsers",
            url = "${microinvent.clients.identity-url:}", path = "/internal/users")
    public interface Users {

        @PostMapping("/names")
        ApiResponse<List<UserName>> names(@RequestBody Ids req);
    }

    public record Ids(List<Integer> ids) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UserName(Integer id, String username, String fullName) {
    }
}
