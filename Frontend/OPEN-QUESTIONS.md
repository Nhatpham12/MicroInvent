# Các điểm cần xác nhận cho PR giao diện vận hành

Cập nhật lần cuối: 06/12/2026

Tài liệu này chỉ liệt kê các quy tắc và hợp đồng tích hợp còn mở liên quan đến những màn dự kiến đưa lên PR này. Dữ liệu và thao tác trong Frontend hiện là mẫu, không thay thế chính sách nghiệp vụ đã được phê duyệt.

## Quy tắc nghiệp vụ

### Giữ hàng

- Cần xác nhận thời hạn giữ mặc định, số lần/gia hạn tối đa và cách xử lý khi hết hạn.
- Cần chốt việc giữ hàng có trừ tồn khả dụng ngay không, cách giải phóng giữ hàng và các vai trò được tạo/gia hạn/giải phóng.

### Chuyển kho

- Cần xác nhận giá trị ngưỡng duyệt chính thức. Mốc `0` hiện yêu cầu MANAGER duyệt mọi phiếu, khớp hành vi backend đã đối chiếu.
- FE mẫu áp dụng quyền hiện thấy trong backend: MANAGER duyệt/từ chối/xử lý sai lệch/hoàn tất; STOREKEEPER hoặc MANAGER tạo/gửi/xuất/nhận/hủy. ADMIN không tự động bỏ qua quyền MANAGER-only.
- FE giới hạn RESEND/LOSS/RETURN_TO_SOURCE theo loại sai lệch, khóa sai lệch sau khi xử lý và từ chối serial không thuộc phiếu. Cách điều chỉnh tồn khi gửi bù/trả nguồn vẫn chỉ là mô phỏng phía trình duyệt, cần đối chiếu API khi tích hợp.

### Thuê / mượn

- Cần chốt cách tính ngày thuê, thời lượng lẻ, ngày bắt đầu/kết thúc và quy tắc làm tròn tiền.
- Cần xác nhận giá thuê lấy từ sản phẩm, hợp đồng hay cấu hình; giá hiện có thể nhập trong biểu mẫu mẫu.
- Cần chốt thời điểm bắt đầu tính phí phạt quá hạn, công thức, giới hạn phí và cách xử lý tiền cọc/hàng hư hỏng.
- Cần xác định hàng nhận trả tốt, hỏng hoặc chờ kiểm định được đưa vào kho/vị trí nào. Luồng hiện tại chỉ mô phỏng cập nhật trong dữ liệu trình duyệt.

### Phiếu xuất

- Cần quyết định có cho phép tiền cọc lớn hơn tổng giá trị phiếu không; giao diện hiện chỉ kiểm tra định dạng và giá trị không âm.
- VAT 0%, 8%, 10% đang là lựa chọn tĩnh; cần xác nhận đây là mức cố định hay phải cấu hình theo thời gian.

### Danh mục kho

- Cần xác nhận quy tắc khóa mã kho, kho mặc định và việc chỉ kho đang hoạt động được chọn cho nghiệp vụ mới.
- Chưa có số tồn theo kho đáng tin cậy để xác minh điều kiện ngừng kho; cần API kiểm tra tồn trước khi cho phép ngừng.
- Trường người phụ trách hiện dùng mã người dùng; cần xác nhận API và quyền để tải/chọn người phụ trách theo tên.

### Bảo hành

- Cần xác nhận thời điểm bắt đầu bảo hành (ngày bán hay ngày xuất kho), cách tính hạn theo serial và phạm vi áp dụng.
- Cần chốt điều kiện tiếp nhận, luồng kiểm tra/sửa chữa/đổi mới, vai trò xử lý và các trạng thái hồ sơ.
- Chưa thấy Warranty API/service trong hợp đồng OpenAPI hiện có; cần xác nhận API và model theo serial trước khi tích hợp.

### Báo cáo và dashboard

- Cần chốt ngày ghi nhận nghiệp vụ và cách xử lý phiếu hủy, đổi/trả hoặc thanh toán một phần.
- Giá trị phiếu nhập/xuất hiện chỉ là tổng chứng từ mẫu, không phải doanh thu, dòng tiền hay lợi nhuận; cần xác nhận công thức và nguồn dữ liệu kế toán.
- Tồn kho hiện lấy từ dữ liệu danh mục mẫu, chưa có snapshot/lịch sử tồn theo kho để lọc kho hoặc thời điểm.
- Báo cáo thuê/mượn và chuyển kho hiện đếm hợp đồng/trạng thái; chưa tổng hợp phí, cọc, phạt hoặc số tồn thực.

## Hợp đồng tích hợp, quyền và vận hành

- **Vai trò và quyền:** cần xác nhận ma trận quyền theo vai trò/kho, mã backend cho “Bán hàng” (mock hiện dùng `SALES`) và quyền trên từng hành động trong các màn giữ hàng, chuyển kho, thuê/mượn, kho. Đăng nhập và kiểm tra quyền hiện chỉ là demo frontend; không thay thế xác thực/phân quyền backend.
- **Thông báo:** cần chốt loại sự kiện, đối tượng nhận theo vai trò/kho, API danh sách/đánh dấu đã đọc, thời gian lưu và WebSocket/STOMP destination. Trạng thái đọc hiện chỉ lưu trong phiên trình duyệt.
- **Cấu hình:** các giá trị trên màn `/settings` là giá trị seed, chưa tải từ API `/api/v1/settings`. Cần xác nhận nguồn cấu hình, quyền đọc/cập nhật và cách báo lỗi trước khi bật chỉnh sửa. Các mặc định đang hiển thị gồm thời hạn giữ hàng, cảnh báo thuê/chuyển kho, ngưỡng duyệt, công nợ quá hạn và khóa đăng nhập.
- **API danh mục và tồn:** cần xác nhận nguồn tồn theo kho, quyền truy cập kho và hành vi khi API báo thiếu tồn/serial trùng; các màn thuộc PR này hiện chưa tích hợp dữ liệu server.

## Giới hạn hiện tại

- Các màn trong PR dùng dữ liệu mẫu/local; trạng thái và thao tác không được lưu như nghiệp vụ thật sau khi tải lại.
- Phiên đăng nhập demo chỉ dùng `localStorage` để chặn điều hướng giao diện; người dùng có thể bỏ qua bằng công cụ trình duyệt, nên backend vẫn phải xác thực và kiểm tra quyền trên mọi API.
- Báo cáo, dashboard, thông báo, bảo hành và cấu hình chưa được nối API nghiệp vụ. Audit log và backup không thuộc PR này; dùng màn API-backed trong PR riêng sau khi được merge.
- Không dùng số liệu mẫu để ra quyết định kế toán, tồn kho, thanh toán hoặc khôi phục dữ liệu.
