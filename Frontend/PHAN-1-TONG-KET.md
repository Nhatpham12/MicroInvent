# Tổng kết phần 1: Đổi/trả, Kiểm kê, Thanh toán

Ngày: 01/12/2026

## Đã thực hiện

### L10 — Đổi / trả hàng

- Tạo phiếu trả hoặc đổi từ phiếu xuất đã giao; hỗ trợ số lượng, serial, tình trạng hàng và ghi chú.
- Quản lý bản nháp, hoàn tất và hủy phiếu mẫu; kiểm tra số lượng trả không vượt số lượng đã xuất.
- Thêm kiểm tra để phiếu trả chưa hoàn tất không làm giảm số lượng còn được trả.

### L11 — Kiểm kê

- Tạo phiếu kiểm kê từ danh sách sản phẩm và snapshot tồn mẫu tại kho.
- Nhập số đếm thực tế, serial, chênh lệch và ghi chú; hỗ trợ gửi duyệt và duyệt ở luồng mẫu.
- Thêm kiểm tra phải đếm đủ sản phẩm và serial phải khớp số lượng.

### L12 — Thanh toán & công nợ

- Tổng hợp khoản phải thu/chi mẫu từ phiếu nhập, phiếu xuất, thuê/mượn và đổi/trả.
- Ghi nhận thanh toán một phần hoặc toàn phần bằng tiền mặt/chuyển khoản trong store mẫu.
- Hiển thị lịch sử giao dịch mẫu và lọc chứng từ theo chiều thu/chi.

### Hạ tầng dùng chung và kiểm tra

- Thêm danh mục kho dùng chung cho các luồng cần kho; bổ sung store thuê/mượn mà màn thanh toán sử dụng.
- Thêm tests cho các quy tắc số lượng trả, kiểm kê/serial và thanh toán.
- Build, lint và tests đã chạy trong workspace; dữ liệu vẫn là mock/local, chưa nối API nghiệp vụ.

## Chính sách và giới hạn còn mở

- **Đổi/trả:** chưa chốt thời hạn/điều kiện nhận trả, phí, công thức hoàn tiền, xử lý hàng tốt/hỏng, đổi hàng có tự tạo phiếu xuất mới hay không và cách hủy/hoàn tác sau khi hoàn tất. Màn mẫu không cập nhật tồn kho hoặc giao dịch tiền thật.
- **Kiểm kê:** chưa có controller/service kiểm kê để xác nhận API chạy thực tế; chưa chốt quyền lập/đếm/gửi duyệt/duyệt, thời điểm khóa giao dịch và xử lý phiếu bị treo. Tồn theo kho và serial trong bản mẫu chỉ để minh họa; duyệt không tạo movement điều chỉnh tồn thật.
- **Thanh toán/công nợ:** chưa tìm thấy API nghiệp vụ tương ứng để nối. Cách hạch toán tiền cọc, tiền thuê, phí phạt và `paidAmount` chưa thống nhất; hạn thanh toán của phiếu nhập, khấu trừ cọc, hoàn tiền và việc sửa/hủy giao dịch cũng cần chốt.
- Vì các quy tắc trên chưa được xác nhận, các màn chỉ mô phỏng thao tác và không được xem là nguồn số liệu kế toán/tồn kho.

## Bước cần làm trước khi dùng thật

1. Chốt các chính sách và ma trận quyền nêu trên.
2. Xác nhận API/schema và lỗi nghiệp vụ cho từng luồng.
3. Nối API, thay mock bằng dữ liệu server và kiểm tra lại luồng đồng thời/hoàn tác.
