# Kết quả UAT tự động – phần Quân (10/12/2026 13:04)

Gateway `http://localhost:8080`, tenant `tigernet`. **109/109 đạt.**

| Nhóm | Mục | Kết quả | Ghi chú |
|---|---|---|---|
| Q01 Kho | ADMIN tạo kho tạm UATQ10130435 | Đạt |  |
| Q01 Kho | Sửa kho | Đạt |  |
| Q01 Kho | Đặt ngưỡng tồn | Đạt |  |
| Q01 Kho | Tạm ngưng kho | Đạt |  |
| Q01 Kho | Lập phiếu nhập nháp ở kho tạm ngưng | Đạt |  |
| Q01 Kho | Xác nhận phiếu nhập ở kho tạm ngưng → 409 | Đạt | HTTP 409 CONFLICT |
| Q01 Kho | Hủy phiếu nháp | Đạt |  |
| Q01 Kho | Đóng kho trống (close-check đạt) | Đạt |  |
| Q01 Kho | Mã kho trùng → 409 | Đạt | HTTP 409 CONFLICT |
| Q01 Kho | Loại kho sai (enum lạ) → 400 | Đạt | HTTP 400 BAD_REQUEST |
| Q01 Kho | sort lạ → 400 | Đạt | HTTP 400 VALIDATION_ERROR |
| Q01 Kho | Thủ kho tạo kho → 403 | Đạt | HTTP 403 FORBIDDEN |
| Q01 Kho | Kho không tồn tại → 404 | Đạt | HTTP 404 NOT_FOUND |
| Q01 Kho | Không token → 401 | Đạt | HTTP 401 UNAUTHORIZED |
| Q02 Phiếu nhập | Thủ kho HN tạo phiếu nhập 30 SP | Đạt |  |
| Q02 Phiếu nhập | Sửa phiếu nháp (40 SP) | Đạt |  |
| Q02 Phiếu nhập | Thủ kho DN xác nhận phiếu kho HN → 403 | Đạt | HTTP 403 WAREHOUSE_FORBIDDEN |
| Q02 Phiếu nhập | Thủ kho DN sửa phiếu HN sang kho DN → 403 | Đạt | HTTP 403 WAREHOUSE_FORBIDDEN |
| Q02 Phiếu nhập | Xác nhận → cộng tồn | Đạt |  |
| Q02 Phiếu nhập | Xác nhận lần 2 → 409 | Đạt | HTTP 409 CONFLICT |
| Q02 Phiếu nhập | Số lượng 0 → 400 | Đạt | HTTP 400 VALIDATION_ERROR |
| Q02 Phiếu nhập | Bán hàng tạo phiếu nhập → 403 | Đạt | HTTP 403 FORBIDDEN |
| Q02 Phiếu nhập | Phiếu không tồn tại → 404 | Đạt | HTTP 404 NOT_FOUND |
| Q02 Phiếu nhập | sort lạ → 400 | Đạt | HTTP 400 VALIDATION_ERROR |
| Q03 Giữ hàng / hàng hỏng | Bán hàng HN giữ 2 SP cho khách | Đạt |  |
| Q03 Giữ hàng / hàng hỏng | Gia hạn giữ | Đạt |  |
| Q03 Giữ hàng / hàng hỏng | Thủ kho DN nhả hàng giữ kho HN → 403 | Đạt | HTTP 403 WAREHOUSE_FORBIDDEN |
| Q03 Giữ hàng / hàng hỏng | Nhả hàng giữ | Đạt |  |
| Q03 Giữ hàng / hàng hỏng | Nhả lần 2 → 409 | Đạt | HTTP 409 CONFLICT |
| Q03 Giữ hàng / hàng hỏng | Giữ vượt tồn → 409 STOCK_NOT_ENOUGH | Đạt | HTTP 409 STOCK_NOT_ENOUGH |
| Q03 Giữ hàng / hàng hỏng | Thủ kho DN giữ hàng kho HN → 403 | Đạt | HTTP 403 WAREHOUSE_FORBIDDEN |
| Q03 Giữ hàng / hàng hỏng | Lượt giữ không tồn tại → 404 | Đạt | HTTP 404 NOT_FOUND |
| Q03 Giữ hàng / hàng hỏng | Thủ kho HN đánh dấu 1 SP hỏng | Đạt |  |
| Q04 Chuyển kho | Thủ kho HN lập phiếu HN→DN 3 SP | Đạt |  |
| Q04 Chuyển kho | Cùng kho nguồn / đích → 400 | Đạt | HTTP 400 VALIDATION_ERROR |
| Q04 Chuyển kho | Gửi duyệt (giữ hàng kho nguồn) | Đạt |  |
| Q04 Chuyển kho | Thủ kho duyệt → 403 | Đạt | HTTP 403 FORBIDDEN |
| Q04 Chuyển kho | Quản lý duyệt | Đạt |  |
| Q04 Chuyển kho | Thủ kho HN xuất → IN_TRANSIT | Đạt |  |
| Q04 Chuyển kho | Hủy sau khi xuất → 409 | Đạt | HTTP 409 CONFLICT |
| Q04 Chuyển kho | Thủ kho HN nhận thay kho DN → 403 | Đạt | HTTP 403 WAREHOUSE_FORBIDDEN |
| Q04 Chuyển kho | Thủ kho DN nhận thiếu 1 → DISCREPANCY | Đạt |  |
| Q04 Chuyển kho | Cách xử lý sai enum → 400 | Đạt | HTTP 400 BAD_REQUEST |
| Q04 Chuyển kho | Quản lý xử lý sai lệch: mất (LOSS) | Đạt |  |
| Q04 Chuyển kho | Quản lý đóng phiếu | Đạt |  |
| Q05 Kiểm kê | Thủ kho HN lập phiếu kiểm kê có khóa giao dịch | Đạt |  |
| Q05 Kiểm kê | Lập phiếu nhập nháp ở kho đang kiểm kê | Đạt |  |
| Q05 Kiểm kê | Xác nhận phiếu nhập ở kho đang kiểm kê → 409 | Đạt | HTTP 409 CONFLICT |
| Q05 Kiểm kê | Hủy phiếu nháp | Đạt |  |
| Q05 Kiểm kê | Gửi duyệt khi chưa đếm → 400 | Đạt | HTTP 400 VALIDATION_ERROR |
| Q05 Kiểm kê | Nhập số đếm = 103 | Đạt |  |
| Q05 Kiểm kê | Gửi duyệt | Đạt |  |
| Q05 Kiểm kê | Thủ kho tự duyệt → 403 | Đạt | HTTP 403 FORBIDDEN |
| Q05 Kiểm kê | Quản lý duyệt → mở khóa kho | Đạt |  |
| Q05 Kiểm kê | Thủ kho DN lập kiểm kê kho HN → 403 | Đạt | HTTP 403 WAREHOUSE_FORBIDDEN |
| Q06 Phiếu xuất | Bán hàng HN lập phiếu xuất 2 SP | Đạt |  |
| Q06 Phiếu xuất | Sửa phiếu (3 SP) | Đạt |  |
| Q06 Phiếu xuất | Xuất khi chưa xác nhận → 409 | Đạt | HTTP 409 CONFLICT |
| Q06 Phiếu xuất | Thủ kho xác nhận | Đạt |  |
| Q06 Phiếu xuất | Thủ kho DN xuất phiếu kho HN → 403 | Đạt | HTTP 403 WAREHOUSE_FORBIDDEN |
| Q06 Phiếu xuất | Thủ kho xuất → trừ tồn | Đạt |  |
| Q06 Phiếu xuất | Hủy phiếu đã xuất → 409 | Đạt | HTTP 409 CONFLICT |
| Q06 Phiếu xuất | Xuất vượt quyền vai trò (bán hàng bấm xuất) → 403 | Đạt | HTTP 403 FORBIDDEN |
| Q06 Phiếu xuất | Phiếu không tồn tại → 404 | Đạt | HTTP 404 NOT_FOUND |
| Q07 Đổi trả | Trả nhiều hơn số đã bán → 400 | Đạt | HTTP 400 VALIDATION_ERROR |
| Q07 Đổi trả | Bán hàng lập phiếu trả 1 SP | Đạt |  |
| Q07 Đổi trả | Bán hàng hoàn tất → 403 | Đạt | HTTP 403 FORBIDDEN |
| Q07 Đổi trả | Thủ kho hoàn tất (nhập hàng trả) | Đạt |  |
| Q07 Đổi trả | Hủy phiếu đã hoàn tất → 409 | Đạt | HTTP 409 CONFLICT |
| Q08 Cho thuê | Bán hàng HN lập phiếu thuê 2 SP | Đạt |  |
| Q08 Cho thuê | Hạn trả trước ngày bắt đầu → 400 | Đạt | HTTP 400 VALIDATION_ERROR |
| Q08 Cho thuê | Gia hạn | Đạt |  |
| Q08 Cho thuê | Trả quá số đang thuê → 400 | Đạt | HTTP 400 VALIDATION_ERROR |
| Q08 Cho thuê | Khách trả 1 SP tại kho DN (kho khác) | Đạt |  |
| Q08 Cho thuê | Hủy phiếu đã trả một phần → 409 | Đạt | HTTP 409 CONFLICT |
| Q08 Cho thuê | Loại phiếu sai enum → 400 | Đạt | HTTP 400 BAD_REQUEST |
| Q08 Cho thuê | Thủ kho DN lập phiếu thuê kho HN → 403 | Đạt | HTTP 403 WAREHOUSE_FORBIDDEN |
| Q09 Nhật ký thao tác | inventory-service CREATE WAREHOUSE | Đạt |  |
| Q09 Nhật ký thao tác | inventory-service UPDATE WAREHOUSE | Đạt |  |
| Q09 Nhật ký thao tác | inventory-service UPDATE MIN_STOCK | Đạt |  |
| Q09 Nhật ký thao tác | inventory-service CHANGE_STATUS WAREHOUSE | Đạt |  |
| Q09 Nhật ký thao tác | procurement-service CREATE RECEIPT | Đạt |  |
| Q09 Nhật ký thao tác | procurement-service UPDATE RECEIPT | Đạt |  |
| Q09 Nhật ký thao tác | procurement-service CONFIRM RECEIPT | Đạt |  |
| Q09 Nhật ký thao tác | inventory-service CREATE HOLD | Đạt |  |
| Q09 Nhật ký thao tác | inventory-service EXTEND HOLD | Đạt |  |
| Q09 Nhật ký thao tác | inventory-service RELEASE HOLD | Đạt |  |
| Q09 Nhật ký thao tác | inventory-service MARK_DAMAGED DAMAGED | Đạt |  |
| Q09 Nhật ký thao tác | inventory-service CREATE TRANSFER | Đạt |  |
| Q09 Nhật ký thao tác | inventory-service SUBMIT TRANSFER | Đạt |  |
| Q09 Nhật ký thao tác | inventory-service APPROVE TRANSFER | Đạt |  |
| Q09 Nhật ký thao tác | inventory-service SHIP TRANSFER | Đạt |  |
| Q09 Nhật ký thao tác | inventory-service RECEIVE TRANSFER | Đạt |  |
| Q09 Nhật ký thao tác | inventory-service RESOLVE_DISCREPANCY TRANSFER | Đạt |  |
| Q09 Nhật ký thao tác | inventory-service COMPLETE TRANSFER | Đạt |  |
| Q09 Nhật ký thao tác | inventory-service CREATE STOCKTAKE | Đạt |  |
| Q09 Nhật ký thao tác | inventory-service COUNT STOCKTAKE | Đạt |  |
| Q09 Nhật ký thao tác | inventory-service SUBMIT STOCKTAKE | Đạt |  |
| Q09 Nhật ký thao tác | inventory-service APPROVE STOCKTAKE | Đạt |  |
| Q09 Nhật ký thao tác | sales-service CREATE EXPORT_SLIP | Đạt |  |
| Q09 Nhật ký thao tác | sales-service UPDATE EXPORT_SLIP | Đạt |  |
| Q09 Nhật ký thao tác | sales-service CONFIRM EXPORT_SLIP | Đạt |  |
| Q09 Nhật ký thao tác | sales-service EXPORT EXPORT_SLIP | Đạt |  |
| Q09 Nhật ký thao tác | sales-service CREATE SALES_RETURN | Đạt |  |
| Q09 Nhật ký thao tác | sales-service COMPLETE SALES_RETURN | Đạt |  |
| Q09 Nhật ký thao tác | rental-service CREATE RENTAL | Đạt |  |
| Q09 Nhật ký thao tác | rental-service UPDATE RENTAL | Đạt |  |
| Q09 Nhật ký thao tác | rental-service RETURN RENTAL | Đạt |  |
| Q09 Nhật ký thao tác | Dòng EXPORT ghi đúng người / kho | Đạt | thukho.hn / kho 1 |
