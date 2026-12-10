# UAT phần Quân (T51 – W10) và nhật ký thao tác (UAT-01)

Kế hoạch chỉ có 9 tuần; tuần W10 Quân làm phần việc của mình trong **T51 – UAT theo tiêu chí SRS mục 8** cho các
service mình phụ trách (inventory, procurement, sales – phiếu xuất / đổi trả, rental), và sửa lỗi **UAT-01** mà Nhật
ghi ở `Docs/uat/huong-dan-uat.md` mục 4 (nhánh `feature/nhat-w10-uat-handover`): các service này chưa ghi Nhật ký
thao tác. Mẫu ghi lỗi dùng chung mục 4 của hướng dẫn đó.

Nhánh `quan/w10` (tách từ `main` 10/12/2026).

## 1. UAT-01 – nhật ký thao tác (đã sửa)

Mỗi thao tác ghi event `audit.log` vào `outbox_events` **cùng transaction** với nghiệp vụ (thao tác lỗi / rollback thì
không có dòng nhật ký), OutboxRelay đẩy lên RabbitMQ, report-service ghi `audit_logs`. `warehouseId` = kho thực hiện
thao tác để màn Nhật ký lọc được theo kho; `before` / `after` chỉ ghi mã, trạng thái, số lượng, tiền – không ghi serial
dài. Lớp ghi: `InventoryAudit`, `ProcurementAudit` (procurement dùng outbox riêng của service), `SalesAudit`,
`RentalAudit` – cùng mẫu với `CatalogAudit`.

| Dịch vụ | entity | action | Kho ghi nhận |
|---|---|---|---|
| inventory-service | `WAREHOUSE` | `CREATE`, `UPDATE`, `CHANGE_STATUS` (kèm lý do), `SET_DEFAULT` | kho đó |
| inventory-service | `MIN_STOCK` | `UPDATE` (danh sách SP + ngưỡng mới, null = bỏ ngưỡng) | kho đó |
| inventory-service | `HOLD` | `CREATE` (1 dòng cho cả lượt giữ nhiều serial), `EXTEND`, `RELEASE` | kho giữ |
| inventory-service | `DAMAGED` | `MARK_DAMAGED` | kho đó |
| inventory-service | `TRANSFER` | `CREATE`, `UPDATE`, `SUBMIT`, `APPROVE`, `REJECT`, `CANCEL`, `SHIP` | kho nguồn |
| inventory-service | `TRANSFER` | `RECEIVE`, `RESOLVE_DISCREPANCY`, `COMPLETE` | kho đích |
| inventory-service | `STOCKTAKE` | `CREATE`, `COUNT`, `SUBMIT`, `APPROVE` (đã có từ W8), `CANCEL` | kho kiểm kê |
| procurement-service | `RECEIPT` | `CREATE`, `UPDATE`, `CONFIRM`, `CANCEL` | kho nhận |
| sales-service | `EXPORT_SLIP` | `CREATE`, `UPDATE`, `SPLIT`, `CONFIRM`, `EXPORT`, `CANCEL` | kho xuất |
| sales-service | `SALES_RETURN` | `CREATE`, `COMPLETE`, `CANCEL` | kho nhận trả |
| rental-service | `RENTAL` | `CREATE`, `UPDATE`, `RETURN` (kho nhận trả), `CANCEL` | kho xuất / kho nhận trả |

Không ghi: API nội bộ `/internal/**` (thao tác của người dùng đã ghi ở service gọi), job tự nhả giữ hàng hết hạn
(không có người thao tác). Thanh toán (`PAYMENT_IN` / `PAYMENT_OUT`) là phần của Nhật (`PaymentAudit`).

Test: unit / integration cũ sửa lại vì outbox có thêm dòng `audit.log`, và thêm kiểm thứ tự action (kiểm kê
`CREATE → COUNT → SUBMIT → APPROVE`, chuyển kho, đổi trả `CREATE → COMPLETE`, thuê, phiếu nhập `CONFIRM`, phiếu xuất
`EXPORT` đúng người / kho). Thêm `ReceiptServiceTest.confirmCancelUpdateOfOtherWarehouseForbidden`.

## 2. Kiểm tra tự động (`Backend/deploy/uat/uat_quan.py`)

Gọi API thật qua api-gateway bằng các tài khoản demo (`quanly`, `thukho.hn`, `banhang.hn`, `thukho.dn`, `admin`),
chạy đủ luồng nghiệp vụ, thử ca sai và cuối cùng đọc `/api/v1/audit-logs` để kiểm mỗi thao tác có đúng 1 loại dòng
nhật ký. Chạy sau khi hệ thống đã lên và đã nạp `seed_demo.py`:

```bat
cd Backend
set GATEWAY_URL=http://localhost:8080
set ADMIN_PASSWORD=<mật khẩu ADMIN>
set DEMO_PASSWORD=<mật khẩu đã dùng khi chạy seed_demo.py>
set PYTHONIOENCODING=utf-8
python deploy\uat\uat_quan.py --report ..\Docs\uat\ket-qua-uat-quan.md
```

Mỗi lần chạy tạo dữ liệu mới (kho tạm `UATQ<ngày giờ>` rồi đóng kho; phiếu ghi chú `[uat-quan]`) nên chạy được nhiều
lần. Mã thoát 0 = đạt hết.

| Nhóm | Luồng đúng | Ca sai (mã mong đợi) |
|---|---|---|
| Q01 Kho | ADMIN tạo / sửa kho, đặt ngưỡng, tạm ngưng, đóng kho trống | xác nhận phiếu nhập ở kho tạm ngưng 409; mã trùng 409; enum lạ 400; `sort` lạ 400; thủ kho tạo kho 403; kho không có 404; không token 401 |
| Q02 Phiếu nhập | tạo, sửa nháp, xác nhận | thủ kho kho khác xác nhận / sửa phiếu sang kho mình 403; xác nhận lần 2 409; SL 0 400; bán hàng tạo 403; 404; `sort` lạ 400 |
| Q03 Giữ hàng / hỏng | giữ, gia hạn, nhả; đánh dấu hỏng | nhả lần 2 409; giữ vượt tồn 409 `STOCK_NOT_ENOUGH`; thủ kho kho khác giữ / nhả 403; 404 |
| Q04 Chuyển kho | HN→DN: lập, gửi duyệt, quản lý duyệt, xuất, DN nhận thiếu → sai lệch, xử lý LOSS, đóng phiếu | cùng kho 400; thủ kho duyệt 403; hủy sau khi xuất 409; kho nguồn nhận thay 403; cách xử lý sai enum 400 |
| Q05 Kiểm kê | lập (khóa giao dịch), đếm, gửi duyệt, quản lý duyệt | xác nhận phiếu nhập khi kho đang khóa kiểm kê 409; gửi duyệt khi chưa đếm 400; thủ kho tự duyệt 403; thủ kho kho khác lập 403 |
| Q06 Phiếu xuất | lập, sửa, xác nhận, xuất | xuất khi chưa xác nhận 409; thủ kho kho khác xuất 403; hủy phiếu đã xuất 409; bán hàng bấm xuất 403; 404 |
| Q07 Đổi trả | lập phiếu trả 1 SP, thủ kho hoàn tất | trả quá số đã bán 400; bán hàng hoàn tất 403; hủy phiếu đã hoàn tất 409 |
| Q08 Cho thuê | lập, gia hạn, trả 1 SP tại kho khác (DN) | hạn trả trước ngày bắt đầu 400; trả quá số đang thuê 400; hủy khi đã trả 409; enum lạ 400; thủ kho kho khác lập 403 |
| Q09 Nhật ký | mọi thao tác ở trên có dòng nhật ký; dòng `EXPORT` ghi đúng `thukho.hn` / kho HN01 | – |

**Kết quả 10/12/2026** (máy dev Windows 10; 12 service chạy từ jar, profile `dev`, `-Xmx256m`; MySQL 8.4, Redis,
RabbitMQ, Mailpit qua `docker compose`; DB trống rồi nạp `seed_demo.py`):
[ket-qua-uat-quan-2026-12-10.md](ket-qua-uat-quan-2026-12-10.md) – **109/109 đạt**. Log 12 service không có dòng
`ERROR`; `outbox_events` loại `audit.log` của 4 service đều `PUBLISHED` (không còn `PENDING` / `FAILED`).

Hai lần chạy đầu có mục không đạt, đều do script (đã sửa script, không phải lỗi hệ thống): phiếu nhập từ NCC phải có
`supplierId`; thủ kho không được gán kho tạm nên thử nhập vào kho tạm ngưng nhận 403 (đúng) thay vì 409 – đổi sang
`quanly`; phiếu **nháp** lập được ở kho tạm ngưng / đang kiểm kê (không đụng tồn), bị chặn ở bước **xác nhận** – script
kiểm ở bước xác nhận.

Cần chạy lại trên VPS demo sau khi deploy bản có nhánh này để có số liệu chính thức cho báo cáo.

## 3. Lỗi ghi nhận

| Mã | Mức | Màn / API | Bước tái hiện | Thực tế | Mong đợi | Người sửa | Trạng thái |
|---|---|---|---|---|---|---|---|
| UAT-01 | Medium | Nhật ký thao tác | Tạo kho, giữ hàng, phiếu nhập / xuất / chuyển / kiểm kê / thuê / đổi trả | Không có dòng nhật ký | Có dòng CREATE / CONFIRM... | Quân | **Đã sửa** (mục 1, kiểm ở Q09) |
| UAT-Q01 | Low | `PATCH /warehouses/{id}/status` CLOSED | Tạm ngưng kho, lập phiếu nhập **nháp** ở kho đó, đóng kho | Đóng được; phiếu nháp vẫn ở kho đã đóng (không xác nhận được, chỉ hủy được) | close-check báo còn phiếu nhập nháp chưa xử lý | Quân | Mở – close-check hiện chỉ xem tồn, chuyển kho, kiểm kê, giữ hàng, hàng đang thuê (dữ liệu trong inventory); phiếu nhập nháp nằm ở procurement nên cần gọi sang service đó. Không mất dữ liệu, không lệch tồn → ghi vào "hạn chế" nếu không kịp |

Không có lỗi Critical / High ở phần Quân.
