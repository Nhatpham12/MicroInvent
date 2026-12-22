-- rental-service – tiền thuê theo ngày thực (sửa theo review lại PR #25, 🟠B)

-- Mỗi lượt trả chốt SL × giá/ngày × số ngày từ ngày bắt đầu tới ngày trả, không quá hạn trả, tối thiểu 1 ngày
-- (trước đây tính tới hạn trả dù trả sớm). Hủy phiếu = 0. Tính lại cho các lượt trả đã ghi.
UPDATE rental_return_items ri
  JOIN rental_returns r   ON r.id = ri.return_id
  JOIN rental_contracts c ON c.id = r.contract_id
  JOIN rental_items i     ON i.id = ri.rental_item_id
SET ri.rent_amount = CASE WHEN c.status = 'CANCELLED' THEN 0
    ELSE i.daily_rate * ri.qty * GREATEST(1, DATEDIFF(LEAST(r.return_date, c.due_date), c.start_date)) END;

-- total_rent giờ chỉ là tiền đã chốt (Σ rent_amount). Phần chưa trả của phiếu đang mở tính lúc đọc:
-- (qty − returned_qty) × daily_rate × GREATEST(1, DATEDIFF(LEAST(hôm nay, due_date), start_date)).
UPDATE rental_contracts c
SET c.total_rent = (SELECT COALESCE(SUM(ri.rent_amount), 0)
                      FROM rental_return_items ri JOIN rental_returns r ON r.id = ri.return_id
                     WHERE r.contract_id = c.id);
