import { create } from 'zustand'

export type WarehouseType = 'MAIN' | 'BRANCH' | 'WARRANTY' | 'DAMAGED'
export type WarehouseStatus = 'ACTIVE' | 'SUSPENDED' | 'CLOSED'

export type WarehouseInput = {
  code: string
  name: string
  type: WarehouseType
  address: string
  province: string
  phone: string
  email: string
  managerUserId: number | null
  color: string
  note: string
}

export type Warehouse = WarehouseInput & {
  id: number
  status: WarehouseStatus
  isDefault: boolean
  isStocktakeLocked: boolean
  totalQty: number | null
  stockValue: number | null
  createdAt: string
  updatedAt: string
}

export type WarehouseCloseBlocker = {
  type: 'STOCK_REMAINING' | 'IN_TRANSIT' | 'OPEN_DOCUMENTS' | 'ACTIVE_HOLDS' | 'ACTIVE_RENTALS'
  count: number
  message: string
}

const initialWarehouses: Warehouse[] = [
  {
    id: 1,
    code: 'HN01',
    name: 'Kho Hà Nội',
    type: 'MAIN',
    address: 'Số 12, đường Nguyễn Trãi',
    province: 'Hà Nội',
    phone: '024 3822 1001',
    email: 'hn01@example.com',
    managerUserId: null,
    color: '#315ED2',
    note: 'Kho mặc định của hệ thống.',
    status: 'ACTIVE',
    isDefault: true,
    isStocktakeLocked: false,
    totalQty: null,
    stockValue: null,
    createdAt: '2026-10-25T09:00:00',
    updatedAt: '2026-10-25T09:00:00',
  },
  {
    id: 2,
    code: 'HCM01',
    name: 'Kho Hồ Chí Minh',
    type: 'BRANCH',
    address: 'Số 18, đường Cộng Hòa',
    province: 'TP. Hồ Chí Minh',
    phone: '028 3822 1002',
    email: 'hcm01@example.com',
    managerUserId: null,
    color: '#168A72',
    note: '',
    status: 'ACTIVE',
    isDefault: false,
    isStocktakeLocked: false,
    totalQty: null,
    stockValue: null,
    createdAt: '2026-10-27T09:00:00',
    updatedAt: '2026-10-27T09:00:00',
  },
  {
    id: 3,
    code: 'DN01',
    name: 'Kho Đà Nẵng',
    type: 'BRANCH',
    address: 'Số 6, đường Nguyễn Văn Linh',
    province: 'Đà Nẵng',
    phone: '0236 3822 1003',
    email: 'dn01@example.com',
    managerUserId: null,
    color: '#D97706',
    note: '',
    status: 'ACTIVE',
    isDefault: false,
    isStocktakeLocked: false,
    totalQty: null,
    stockValue: null,
    createdAt: '2026-10-29T09:00:00',
    updatedAt: '2026-10-29T09:00:00',
  },
]

type WarehouseStore = {
  warehouses: Warehouse[]
  create: (input: WarehouseInput) => { warehouse: Warehouse | null; error: string | null }
  update: (id: number, input: WarehouseInput) => string | null
  setDefault: (id: number) => string | null
  changeStatus: (id: number, status: WarehouseStatus, blockers?: WarehouseCloseBlocker[]) => string | null
}

function validateInput(input: WarehouseInput) {
  const code = input.code.trim()
  if (!/^[A-Za-z0-9_-]{1,20}$/.test(code)) return 'Mã kho chỉ được gồm chữ, số, gạch dưới hoặc gạch nối; tối đa 20 ký tự.'
  if (!input.name.trim() || input.name.trim().length > 100) return 'Tên kho là bắt buộc và tối đa 100 ký tự.'
  if (!input.address.trim() || input.address.trim().length > 255) return 'Địa chỉ kho là bắt buộc và tối đa 255 ký tự.'
  if (input.province.length > 100 || input.phone.length > 20 || input.email.length > 100) return 'Một hoặc nhiều thông tin liên hệ vượt quá độ dài cho phép.'
  if (input.email && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(input.email.trim())) return 'Email kho không hợp lệ.'
  if (input.color && !/^#[0-9a-fA-F]{6}$/.test(input.color)) return 'Màu nhận diện phải có dạng #RRGGBB.'
  return null
}

export const warehouseSeed = initialWarehouses

export const useWarehouseStore = create<WarehouseStore>((set, get) => ({
  warehouses: initialWarehouses,
  create: (input) => {
    const error = validateInput(input)
    if (error) return { warehouse: null, error }
    const code = input.code.trim().toUpperCase()
    if (get().warehouses.some((item) => item.code.toLocaleLowerCase() === code.toLocaleLowerCase())) {
      return { warehouse: null, error: 'Mã kho đã tồn tại.' }
    }
    const now = new Date().toISOString()
    const id = Math.max(0, ...get().warehouses.map((item) => item.id)) + 1
    const warehouse: Warehouse = {
      ...input,
      code,
      name: input.name.trim(),
      address: input.address.trim(),
      province: input.province.trim(),
      phone: input.phone.trim(),
      email: input.email.trim(),
      color: input.color.trim(),
      note: input.note.trim(),
      id,
      status: 'ACTIVE',
      isDefault: !get().warehouses.some((item) => item.isDefault),
      isStocktakeLocked: false,
      totalQty: null,
      stockValue: null,
      createdAt: now,
      updatedAt: now,
    }
    set((state) => ({ warehouses: [warehouse, ...state.warehouses] }))
    return { warehouse, error: null }
  },
  update: (id, input) => {
    const warehouse = get().warehouses.find((item) => item.id === id)
    if (!warehouse) return 'Không tìm thấy kho.'
    const error = validateInput(input)
    if (error) return error
    set((state) => ({
      warehouses: state.warehouses.map((item) => item.id === id
        ? {
            ...item,
            name: input.name.trim(),
            type: input.type,
            address: input.address.trim(),
            province: input.province.trim(),
            phone: input.phone.trim(),
            email: input.email.trim(),
            managerUserId: input.managerUserId,
            color: input.color.trim(),
            note: input.note.trim(),
            updatedAt: new Date().toISOString(),
          }
        : item),
    }))
    return null
  },
  setDefault: (id) => {
    const warehouse = get().warehouses.find((item) => item.id === id)
    if (!warehouse) return 'Không tìm thấy kho.'
    if (warehouse.status !== 'ACTIVE') return 'Chỉ kho đang hoạt động mới được đặt làm mặc định.'
    set((state) => ({
      warehouses: state.warehouses.map((item) => ({ ...item, isDefault: item.id === id })),
    }))
    return null
  },
  changeStatus: (id, status, blockers = []) => {
    const warehouse = get().warehouses.find((item) => item.id === id)
    if (!warehouse) return 'Không tìm thấy kho.'
    if (status !== 'ACTIVE' && warehouse.isDefault) {
      return 'Không thể ngừng kho mặc định. Hãy đặt kho khác làm mặc định trước.'
    }
    if (status === 'CLOSED' && blockers.length) {
      return `Chưa thể ngừng hoạt động: ${blockers.map((item) => item.message).join('; ')}.`
    }
    set((state) => ({
      warehouses: state.warehouses.map((item) => item.id === id
        ? { ...item, status, updatedAt: new Date().toISOString() }
        : item),
    }))
    return null
  },
}))

export function warehouseTypeLabel(type: WarehouseType) {
  return {
    MAIN: 'Kho chính',
    BRANCH: 'Kho chi nhánh',
    WARRANTY: 'Kho bảo hành',
    DAMAGED: 'Kho hàng hỏng',
  }[type]
}

export function warehouseStatusLabel(status: WarehouseStatus) {
  return {
    ACTIVE: 'Đang hoạt động',
    SUSPENDED: 'Tạm ngưng',
    CLOSED: 'Đã ngừng',
  }[status]
}
