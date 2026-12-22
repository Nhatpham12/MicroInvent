export type CatalogKind = 'products' | 'groups' | 'suppliers' | 'customers'

export type CatalogRow = {
  id: number
  code: string
  name: string
  [key: string]: string | number | boolean | null | undefined
}

export type Option = { value: string; label: string }

export type CatalogField = {
  key: string
  label: string
  placeholder: string
  required?: boolean
  type?: 'text' | 'number' | 'email' | 'select' | 'checkbox'
  options?: Option[]
  /** Options lấy từ danh sách nhóm sản phẩm (BFF /catalog/lookups) thay vì cố định. */
  optionsFrom?: 'groups'
  /** Mã chỉ nhập khi tạo; backend không cho đổi sau đó. */
  createOnly?: boolean
}

export type CatalogFilter = { key: string; label: string; options?: Option[]; optionsFrom?: 'groups' }

export type CatalogConfig = {
  kind: CatalogKind
  title: string
  breadcrumb: string
  action: string
  searchPlaceholder: string
  tabs: { label: string; value: string }[]
  /** Tên tham số query ứng với tab đang chọn (tab "all" thì không gửi). */
  tabParam?: string
  filters: CatalogFilter[]
  columns: { key: string; label: string; width: number }[]
  fields: CatalogField[]
  /** Danh sách chỉ che số tài khoản / CCCD; mở xem/sửa phải lấy chi tiết để có giá trị đầy đủ (nếu được phép). */
  hasDetail: boolean
}

export function serializeCatalogRows(
  columns: CatalogConfig['columns'],
  rows: CatalogRow[],
  formatValue: (key: string, value: string | number | boolean | null | undefined) => string,
) {
  const escapeCsvValue = (value: string) => {
    const safeValue = /^[\t\r=+\-@]/.test(value) ? `'${value}` : value
    return `"${safeValue.replace(/"/g, '""')}"`
  }
  const csvRows = [
    columns.map((column) => column.label),
    ...rows.map((row) =>
      columns.map((column) => formatValue(column.key, row[column.key])),
    ),
  ]

  return `\uFEFF${csvRows.map((row) => row.map(escapeCsvValue).join(',')).join('\r\n')}`
}

export function refreshSelectedCatalogRows(
  selectedRows: CatalogRow[],
  refreshedRows: CatalogRow[],
) {
  const rowsById = new Map(refreshedRows.map((row) => [row.id, row]))
  let changed = false
  const nextRows = selectedRows.map((row) => {
    const refreshedRow = rowsById.get(row.id)
    if (!refreshedRow || refreshedRow === row) return row
    changed = true
    return refreshedRow
  })

  return changed ? nextRows : selectedRows
}

const sortOptions: Option[] = [
  { value: 'name,asc', label: 'Tên A-Z' },
  { value: 'name,desc', label: 'Tên Z-A' },
]

const customerTypes: Option[] = [
  { value: 'RETAIL', label: 'Bán lẻ' },
  { value: 'BUSINESS', label: 'Doanh nghiệp' },
]

export const catalogConfigs: Record<CatalogKind, CatalogConfig> = {
  products: {
    kind: 'products',
    title: 'Sản phẩm',
    breadcrumb: 'Trang chủ / Danh mục / Sản phẩm',
    action: '+ Thêm sản phẩm',
    searchPlaceholder: 'Tìm mã, tên sản phẩm…',
    tabs: [
      { label: 'Tất cả', value: 'all' },
      { label: 'Có serial', value: 'serial' },
      { label: 'Dưới ngưỡng tồn', value: 'low-stock' },
    ],
    tabParam: 'tab',
    filters: [
      { key: 'groupId', label: 'Nhóm sản phẩm', optionsFrom: 'groups' },
      {
        key: 'hasSerial',
        label: 'Có serial',
        options: [
          { value: 'true', label: 'Có serial' },
          { value: 'false', label: 'Không serial' },
        ],
      },
    ],
    columns: [
      { key: 'code', label: 'Mã SP', width: 110 },
      { key: 'name', label: 'Tên sản phẩm', width: 220 },
      { key: 'group', label: 'Nhóm', width: 130 },
      { key: 'unit', label: 'Đơn vị', width: 70 },
      { key: 'defaultPriceIn', label: 'Giá nhập', width: 110 },
      { key: 'defaultPriceOut', label: 'Giá bán', width: 110 },
      { key: 'stockAvailable', label: 'Tồn khả dụng', width: 110 },
      { key: 'hasSerial', label: 'Serial', width: 80 },
      { key: 'warrantyMonths', label: 'Bảo hành', width: 100 },
    ],
    fields: [
      { key: 'code', label: 'Mã sản phẩm', placeholder: 'Nhập mã', required: true, createOnly: true },
      { key: 'name', label: 'Tên sản phẩm', placeholder: 'Nhập tên', required: true },
      { key: 'groupId', label: 'Nhóm sản phẩm', placeholder: 'Chọn nhóm', required: true, type: 'select', optionsFrom: 'groups' },
      { key: 'unit', label: 'Đơn vị', placeholder: 'Cái / Bộ', required: true },
      { key: 'defaultPriceIn', label: 'Giá nhập mặc định', placeholder: '0', type: 'number' },
      { key: 'defaultPriceOut', label: 'Giá bán mặc định', placeholder: '0', type: 'number' },
      { key: 'defaultRentPricePerDay', label: 'Giá thuê mặc định / ngày', placeholder: '0', type: 'number' },
      { key: 'minStock', label: 'Tồn tối thiểu', placeholder: '0', type: 'number' },
      { key: 'warrantyMonths', label: 'Bảo hành (tháng)', placeholder: '0', type: 'number' },
      { key: 'hasSerial', label: 'Quản lý theo serial', placeholder: '', type: 'checkbox' },
    ],
    hasDetail: false,
  },
  groups: {
    kind: 'groups',
    title: 'Nhóm sản phẩm',
    breadcrumb: 'Trang chủ / Danh mục / Nhóm sản phẩm',
    action: '+ Thêm nhóm',
    searchPlaceholder: 'Tìm mã, tên nhóm…',
    tabs: [{ label: 'Tất cả', value: 'all' }],
    filters: [{ key: 'sort', label: 'Sắp xếp', options: sortOptions }],
    columns: [
      { key: 'code', label: 'Mã nhóm', width: 140 },
      { key: 'name', label: 'Tên nhóm', width: 260 },
      { key: 'description', label: 'Mô tả', width: 260 },
      { key: 'productCount', label: 'Số sản phẩm', width: 130 },
    ],
    fields: [
      { key: 'code', label: 'Mã nhóm', placeholder: 'Nhập mã nhóm', required: true, createOnly: true },
      { key: 'name', label: 'Tên nhóm', placeholder: 'Nhập tên nhóm', required: true },
      { key: 'description', label: 'Mô tả', placeholder: 'Nhập mô tả' },
    ],
    hasDetail: false,
  },
  suppliers: {
    kind: 'suppliers',
    title: 'Nhà cung cấp',
    breadcrumb: 'Trang chủ / Danh mục / Nhà cung cấp',
    action: '+ Thêm NCC',
    searchPlaceholder: 'Tìm mã, tên, mã số thuế…',
    tabs: [{ label: 'Tất cả', value: 'all' }],
    filters: [{ key: 'sort', label: 'Sắp xếp', options: sortOptions }],
    columns: [
      { key: 'code', label: 'Mã NCC', width: 100 },
      { key: 'name', label: 'Tên nhà cung cấp', width: 230 },
      { key: 'taxCode', label: 'Mã số thuế', width: 130 },
      { key: 'phoneFax', label: 'SĐT / Fax', width: 130 },
      { key: 'email', label: 'Email', width: 180 },
      { key: 'address', label: 'Địa chỉ', width: 210 },
    ],
    fields: [
      { key: 'code', label: 'Mã NCC', placeholder: 'Để trống để tự sinh', createOnly: true },
      { key: 'name', label: 'Tên nhà cung cấp', placeholder: 'Nhập tên', required: true },
      { key: 'taxCode', label: 'Mã số thuế', placeholder: 'Nhập mã số thuế', required: true },
      { key: 'phoneFax', label: 'SĐT / Fax', placeholder: 'Nhập số điện thoại' },
      { key: 'email', label: 'Email', placeholder: 'name@congty.com', type: 'email' },
      { key: 'address', label: 'Địa chỉ', placeholder: 'Nhập địa chỉ' },
      { key: 'bankAccountName', label: 'Tên chủ tài khoản', placeholder: 'Nhập tên chủ tài khoản' },
      { key: 'bankAccountNo', label: 'Số tài khoản', placeholder: 'Nhập số tài khoản' },
      { key: 'bankName', label: 'Ngân hàng', placeholder: 'Nhập tên ngân hàng' },
    ],
    hasDetail: true,
  },
  customers: {
    kind: 'customers',
    title: 'Khách hàng',
    breadcrumb: 'Trang chủ / Danh mục / Khách hàng',
    action: '+ Thêm khách hàng',
    searchPlaceholder: 'Tìm mã, tên, SĐT…',
    tabs: [
      { label: 'Tất cả', value: 'all' },
      { label: 'Bán lẻ', value: 'RETAIL' },
      { label: 'Doanh nghiệp', value: 'BUSINESS' },
    ],
    tabParam: 'customerType',
    filters: [{ key: 'customerType', label: 'Loại khách', options: customerTypes }],
    columns: [
      { key: 'code', label: 'Mã KH', width: 100 },
      { key: 'name', label: 'Tên khách hàng', width: 220 },
      { key: 'customerType', label: 'Loại', width: 110 },
      { key: 'taxCode', label: 'Mã số thuế', width: 130 },
      { key: 'phone', label: 'SĐT', width: 130 },
      { key: 'email', label: 'Email', width: 180 },
      { key: 'address', label: 'Địa chỉ', width: 160 },
    ],
    fields: [
      { key: 'code', label: 'Mã khách hàng', placeholder: 'Để trống để tự sinh', createOnly: true },
      { key: 'name', label: 'Tên khách hàng', placeholder: 'Nhập tên', required: true },
      { key: 'customerType', label: 'Loại khách', placeholder: 'Chọn loại khách', required: true, type: 'select', options: customerTypes },
      { key: 'taxCode', label: 'Mã số thuế (doanh nghiệp)', placeholder: 'Nhập mã số thuế' },
      { key: 'idCardNo', label: 'CCCD / CMND', placeholder: 'Nhập số giấy tờ' },
      { key: 'phone', label: 'Số điện thoại', placeholder: 'Nhập số điện thoại' },
      { key: 'email', label: 'Email', placeholder: 'name@congty.com', type: 'email' },
      { key: 'address', label: 'Địa chỉ', placeholder: 'Nhập địa chỉ' },
    ],
    hasDetail: true,
  },
}
