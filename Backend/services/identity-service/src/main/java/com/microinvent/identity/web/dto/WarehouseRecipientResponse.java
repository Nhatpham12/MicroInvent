package com.microinvent.identity.web.dto;

/**
 * Người dùng nhận cảnh báo của một kho (API nội bộ #54).
 *
 * @param allWarehouses true = vai trò xem mọi kho (ADMIN, MANAGER, ACCOUNTANT…), không cần được gán kho
 * @param canWrite quyền ghi trên kho; vai trò mọi kho luôn true
 */
public record WarehouseRecipientResponse(Integer id, String username, String fullName, String email, String role,
        boolean allWarehouses, boolean canWrite) {
}
