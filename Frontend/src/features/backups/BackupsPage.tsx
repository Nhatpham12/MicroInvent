import { AppShell } from '../../components/AppShell'
import './BackupsPage.css'

const restoreRequirements = [
  'Xác định phạm vi dữ liệu và tenant được khôi phục.',
  'Kiểm tra tính toàn vẹn và phiên bản của bản sao lưu.',
  'Yêu cầu người có thẩm quyền xác nhận trước khi ghi đè dữ liệu.',
  'Ghi lại người thao tác, thời điểm, kết quả và phương án quay lui.',
]

function BackupsPage() {
  return (
    <AppShell activePath="/backups">
      <div className="backups-page">
        <div className="backups-heading">
          <div>
            <p className="backups-breadcrumb">Trang chủ / Sao lưu &amp; khôi phục</p>
            <h1>Sao lưu &amp; khôi phục</h1>
            <p className="backups-subtitle">Theo dõi trạng thái bảo vệ dữ liệu và yêu cầu vận hành.</p>
          </div>
          <span className="backups-status-badge"><i /> Backend chưa sẵn sàng</span>
        </div>

        <section aria-label="Trạng thái sao lưu" className="backups-summary">
          <article>
            <span>Tích hợp sao lưu</span>
            <strong>Chưa khả dụng</strong>
            <small>Chưa có job hoặc API thực thi</small>
          </article>
          <article>
            <span>Bản sao lưu gần nhất</span>
            <strong>Chưa có dữ liệu</strong>
            <small>Lịch sử chưa tải từ backend</small>
          </article>
          <article>
            <span>Khôi phục dữ liệu</span>
            <strong>Đang khóa</strong>
            <small>Chờ quy trình và quyền phê duyệt</small>
          </article>
        </section>

        <section aria-labelledby="backups-create-title" className="backups-card">
          <div className="backups-card-heading">
            <div>
              <h2 id="backups-create-title">Tạo bản sao lưu</h2>
              <p>Backup tự động hoặc thủ công sẽ khả dụng khi backend có job/API và chính sách lưu trữ.</p>
            </div>
            <button className="backups-primary-button" disabled type="button">Tạo bản sao lưu</button>
          </div>
          <div className="backups-unavailable">
            <span aria-hidden="true">!</span>
            <div>
              <strong>Chưa thể tạo bản sao lưu từ giao diện</strong>
              <p>Schema có bảng ghi lịch sử backup, nhưng hiện chưa tìm thấy tiến trình tạo file hoặc endpoint để khởi chạy và theo dõi.</p>
            </div>
          </div>
          <dl className="backups-policy-list">
            <div><dt>Phạm vi dữ liệu</dt><dd>Chưa xác định</dd></div>
            <div><dt>Lịch chạy và thời hạn lưu</dt><dd>Chưa xác định</dd></div>
            <div><dt>Nơi lưu và mã hóa</dt><dd>Chưa xác định</dd></div>
          </dl>
        </section>

        <section aria-labelledby="backups-history-title" className="backups-card">
          <div className="backups-card-heading">
            <div>
              <h2 id="backups-history-title">Lịch sử sao lưu</h2>
              <p>Chưa có bản ghi lịch sử được tải từ API.</p>
            </div>
          </div>
          <div className="backups-table-scroll">
            <table className="backups-table">
              <thead><tr><th>Bắt đầu</th><th>Loại</th><th>Trạng thái</th><th>Kích thước</th><th>Người thực hiện</th></tr></thead>
              <tbody>
                <tr>
                  <td className="backups-empty" colSpan={5}>Lịch sử sẽ hiển thị sau khi backend cung cấp API truy vấn backup_logs.</td>
                </tr>
              </tbody>
            </table>
          </div>
        </section>

        <section aria-labelledby="backups-restore-title" className="backups-card backups-restore-card">
          <div className="backups-card-heading">
            <div>
              <h2 id="backups-restore-title">Khôi phục dữ liệu</h2>
              <p>Khôi phục có thể ghi đè dữ liệu hiện tại và cần quy trình kiểm soát riêng.</p>
            </div>
            <button className="backups-danger-button" disabled type="button">Khôi phục bản sao lưu</button>
          </div>
          <div className="backups-restore-content">
            <div className="backups-restore-warning" role="note">
              Chưa bật tải lên hoặc khôi phục file. Không có backend kiểm tra file, tenant đích, tương thích schema hay phê duyệt thao tác.
            </div>
            <div>
              <h3>Điều kiện cần chốt trước khi bật</h3>
              <ul>
                {restoreRequirements.map((requirement) => <li key={requirement}>{requirement}</li>)}
              </ul>
            </div>
          </div>
        </section>

        <p className="backups-note">
          Màn hình chỉ thể hiện trạng thái tích hợp hiện tại; không tạo, tải xuống, tải lên hoặc khôi phục dữ liệu.
        </p>
      </div>
    </AppShell>
  )
}

export default BackupsPage
