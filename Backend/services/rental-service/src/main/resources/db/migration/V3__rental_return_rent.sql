-- rental-service – tiền thuê của từng lượt trả (T41, sửa theo review PR #25)

-- Tiền thuê của SL trả lượt đó, chốt lúc trả (SL × giá/ngày × số ngày thuê trên phiếu lúc trả; hủy phiếu = 0).
-- Gia hạn sau khi đã trả một phần chỉ tính lại cho phần chưa trả: total_rent = Σ rent_amount đã trả + phần còn lại.
-- Cũng là rentAmount của event rental.returned gửi report-service.
ALTER TABLE rental_return_items
  ADD COLUMN rent_amount DECIMAL(18,2) NOT NULL DEFAULT 0 AFTER qty;
