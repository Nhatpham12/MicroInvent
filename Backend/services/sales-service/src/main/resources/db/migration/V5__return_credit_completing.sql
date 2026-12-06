-- sales-service – đổi / trả trừ công nợ, trạng thái đang hoàn tất (T42, sửa theo review PR #25)

-- Số giảm trừ công nợ của phiếu bán do đổi / trả (giá trị hàng trả − phí, phần dùng để bù nợ của phiếu này).
-- Còn phải thu = total_amount − paid_amount − returned_credit.
ALTER TABLE export_slips
  ADD COLUMN returned_credit DECIMAL(18,2) NOT NULL DEFAULT 0 AFTER paid_amount;

-- COMPLETING: lần hoàn tất trước đã đổi tồn ở inventory (xuất hàng đổi / nhận hàng trả) rồi lỗi → chỉ được bấm
-- hoàn tất lại (khóa cố định, inventory không làm 2 lần), không được hủy.
ALTER TABLE sales_returns
  MODIFY COLUMN status ENUM('DRAFT','COMPLETING','COMPLETED','CANCELLED') NOT NULL DEFAULT 'DRAFT';
