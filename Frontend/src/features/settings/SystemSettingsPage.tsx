import { AppShell } from '../../components/AppShell'
import './SystemSettingsPage.css'

type Setting = {
  key: string
  label: string
  value: string
  unit: string
  description: string
}

type SettingGroup = {
  id: string
  title: string
  description: string
  settings: Setting[]
}

const settingGroups: SettingGroup[] = [
  {
    id: 'warehouse',
    title: 'Vận hành kho',
    description: 'Thời hạn giữ hàng và theo dõi điều chuyển.',
    settings: [
      {
        key: 'HOLD_DAYS',
        label: 'Thời hạn giữ hàng mặc định',
        value: '3',
        unit: 'ngày',
        description: 'Thời hạn mặc định khi tạo lượt giữ hàng.',
      },
      {
        key: 'TRANSFER_OVERDUE_DAYS',
        label: 'Cảnh báo chuyển kho quá hạn',
        value: '3',
        unit: 'ngày',
        description: 'Số ngày dùng để xác định chuyển kho cần theo dõi.',
      },
      {
        key: 'TRANSFER_APPROVAL_THRESHOLD',
        label: 'Ngưỡng bỏ qua duyệt chuyển kho',
        value: '0',
        unit: '₫',
        description: 'Seed backend ghi 0 đồng là tự duyệt mọi phiếu chuyển.',
      },
    ],
  },
  {
    id: 'rental',
    title: 'Thuê / mượn',
    description: 'Các mốc cảnh báo và tính phí đang có trong cấu hình mặc định.',
    settings: [
      {
        key: 'RENT_DUE_WARNING_DAYS',
        label: 'Cảnh báo trước hạn trả',
        value: '7',
        unit: 'ngày',
        description: 'Cảnh báo trước ngày đến hạn của hợp đồng.',
      },
      {
        key: 'RENT_PENALTY_FROM_DAYS',
        label: 'Mốc bắt đầu tính phạt quá hạn',
        value: '10',
        unit: 'ngày',
        description: 'Mốc số ngày trễ theo seed; cách tính tiền phạt vẫn cần chốt.',
      },
    ],
  },
  {
    id: 'finance',
    title: 'Công nợ',
    description: 'Ngưỡng dùng để nhận diện công nợ quá hạn.',
    settings: [
      {
        key: 'DEBT_OVERDUE_DAYS',
        label: 'Công nợ quá hạn',
        value: '30',
        unit: 'ngày',
        description: 'Số ngày đến hạn được cấu hình trong seed backend.',
      },
    ],
  },
  {
    id: 'security',
    title: 'Bảo mật đăng nhập',
    description: 'Giới hạn đăng nhập sai và thời gian khóa tạm thời.',
    settings: [
      {
        key: 'MAX_FAILED_LOGIN',
        label: 'Số lần đăng nhập sai tối đa',
        value: '5',
        unit: 'lần',
        description: 'Backend yêu cầu giá trị lớn hơn 0.',
      },
      {
        key: 'LOCK_MINUTES',
        label: 'Thời gian khóa tạm thời',
        value: '5',
        unit: 'phút',
        description: 'Backend yêu cầu giá trị lớn hơn 0.',
      },
    ],
  },
]

const configuredCount = settingGroups.reduce((count, group) => count + group.settings.length, 0)

function SystemSettingsPage() {
  return (
    <AppShell activePath="/settings">
      <div className="system-settings-page">
        <div className="system-settings-heading">
          <div>
            <p className="system-settings-breadcrumb">Trang chủ / Cấu hình</p>
            <h1>Cấu hình hệ thống</h1>
            <p className="system-settings-subtitle">Các giá trị mặc định có trong seed cấu hình của backend.</p>
          </div>
          <span className="system-settings-readonly-badge">Chỉ xem · chưa kết nối API</span>
        </div>

        <div className="system-settings-summary">
          <article>
            <span>Thiết lập được liệt kê</span>
            <strong>{configuredCount}</strong>
            <small>trong 4 nhóm cấu hình</small>
          </article>
          <article>
            <span>Quyền xem theo backend</span>
            <strong>ADMIN · MANAGER</strong>
            <small>API cập nhật dành cho ADMIN</small>
          </article>
        </div>

        <div className="system-settings-groups">
          {settingGroups.map((group) => (
            <section aria-labelledby={`settings-${group.id}-title`} className="system-settings-group" key={group.id}>
              <div className="system-settings-group-heading">
                <div>
                  <h2 id={`settings-${group.id}-title`}>{group.title}</h2>
                  <p>{group.description}</p>
                </div>
                <span>{group.settings.length} thiết lập</span>
              </div>
              <div className="system-settings-list">
                {group.settings.map((setting) => (
                  <article className="system-setting" key={setting.key}>
                    <div className="system-setting-copy">
                      <h3>{setting.label}</h3>
                      <p>{setting.description}</p>
                      <code>{setting.key}</code>
                    </div>
                    <div className="system-setting-value" aria-label={`${setting.value} ${setting.unit}`}>
                      <strong>{Number(setting.value).toLocaleString('vi-VN')}</strong>
                      <span>{setting.unit}</span>
                    </div>
                  </article>
                ))}
              </div>
            </section>
          ))}
        </div>

        <p className="system-settings-note">
          Đây là giá trị mẫu được đọc từ migration seed, không phải giá trị đang tải từ môi trường chạy.
          Chỉnh sửa chưa bật để tránh thay đổi cấu hình mà không có kết nối API và quyền xác thực thực tế.
        </p>
      </div>
    </AppShell>
  )
}

export default SystemSettingsPage
