# Tổng kết phần 1: Đổi/trả, Kiểm kê, Thanh toán

Ngày: 01/12/2026

## Đã thực hiện

### L10 — Đổi / trả hàng

- Tạo phiếu trả từ phiếu xuất đã giao; hỗ trợ số lượng, serial, tình trạng hàng và ghi chú.
- Quản lý bản nháp, hoàn tất và hủy phiếu mẫu; kiểm tra số lượng trả không vượt số lượng đã xuất.
- Thêm kiểm tra để phiếu trả chưa hoàn tất không làm giảm số lượng còn được trả.

### L11 — Kiểm kê

- Tạo phiếu kiểm kê từ danh sách sản phẩm và snapshot tồn mẫu tại kho.
- Nhập số đếm thực tế, serial, chênh lệch và ghi chú; hỗ trợ gửi duyệt và duyệt ở luồng mẫu.
- Thêm kiểm tra phải đếm đủ sản phẩm và serial phải khớp số lượng.

### L12 — Thanh toán & công nợ

- Tổng hợp khoản phải thu/chi mẫu từ phiếu nhập nhà cung cấp và phiếu xuất bán đủ trạng thái.
- Ghi nhận thanh toán một phần hoặc toàn phần bằng tiền mặt/chuyển khoản; hỗ trợ trừ cọc trên phiếu xuất.
- Hoàn tiền phiếu xuất đã thanh toán, kể cả phiếu đã hủy; trả tiền nhà cung cấp chỉ mở cho vai trò kế toán/quản lý/quản trị.
- Loại phiếu xuất đang chờ xác nhận, phiếu nhập không phải từ nhà cung cấp, thuê/mượn và đổi/trả khỏi luồng ghi nhận thanh toán chưa được backend hỗ trợ.
- Hiển thị lịch sử giao dịch mẫu và lọc chứng từ theo chiều thu/chi.

### Hạ tầng dùng chung và kiểm tra

- Thêm danh mục kho dùng chung cho các luồng cần kho; bổ sung store thuê/mượn mà màn thanh toán sử dụng.
- Thêm tests cho các quy tắc số lượng trả, kiểm kê/serial và thanh toán.
- Build, lint và tests đã chạy trong workspace; dữ liệu vẫn là mock/local, chưa nối API nghiệp vụ.

## Chính sách và giới hạn còn mở

- **Đổi/trả:** chưa chốt thời hạn/điều kiện nhận trả, phí và công thức hoàn tiền. Màn không cho nhập phí/tiền hoàn và store từ chối khoản hoàn tự nhập; luồng đổi hàng chưa tạo phiếu xuất mới. Màn mẫu không cập nhật tồn kho hoặc giao dịch tiền thật.
- **Kiểm kê:** chưa có controller/service kiểm kê để xác nhận API chạy thực tế; quyền duyệt và thời điểm khóa cần đối chiếu với backend. Tồn theo kho và serial trong bản mẫu chỉ để minh họa; duyệt không tạo movement điều chỉnh tồn thật.
- **Thanh toán/công nợ:** các quy tắc FE hiện được giới hạn theo `PaymentService` trên `main`: chỉ thu phiếu xuất đã xác nhận/đã xuất, chỉ chi phiếu nhập từ nhà cung cấp, `DEPOSIT_DEDUCT` chỉ cho phiếu xuất, ngày thanh toán không trước ngày chứng từ và không quá 5 phút trong tương lai. Chưa có nối API hay đối soát giao dịch; lịch sử thanh toán mẫu có thể không chứa đủ chi tiết cho các khoản đã có trước đó.
- Vì các quy tắc trên chưa được xác nhận, các màn chỉ mô phỏng thao tác và không được xem là nguồn số liệu kế toán/tồn kho.

## Bước cần làm trước khi dùng thật

1. Chốt các chính sách và ma trận quyền nêu trên.
2. Xác nhận API/schema và lỗi nghiệp vụ cho từng luồng.
3. Nối API, thay mock bằng dữ liệu server và kiểm tra lại luồng đồng thời/hoàn tác.
