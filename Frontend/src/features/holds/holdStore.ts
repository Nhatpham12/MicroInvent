import { create } from 'zustand'
import { mockSessionUser } from '../auth/mockSession'
import { catalogConfigs } from '../catalog/catalogData'
import { getWarehouseTransactionLock } from '../stocktakes/stocktakeStore'
import { useWarehouseStore, warehouseSeed } from '../warehouses/warehouseStore'
import { getAvailableStock, registerStockAvailabilitySources } from '../inventory/stockAvailability'

export type HoldStatus = 'ACTIVE' | 'RELEASED' | 'CONSUMED' | 'EXPIRED'
export type HoldRefType = 'MANUAL' | 'EXPORT_SLIP' | 'TRANSFER' | 'RENTAL'

export type Hold = {
  id: number
  productId: number
  warehouseId: number
  qty: number
  serial: string
  customerId: number | null
  customerName: string
  heldByUserId: number
  heldByName: string
  refType: HoldRefType
  refId: number | null
  status: HoldStatus
  expiresAt: string | null
  createdAt: string
}

export type CreateHoldInput = {
  productId: number
  warehouseId: number
  qty: number
  serials: string[]
  customerId: number | null
  customerName: string
  expiresAt: string | null
}

const products = catalogConfigs.products.seed
const customers = catalogConfigs.customers.seed

function localDateTime(date: Date) {
  const adjusted = new Date(date.getTime() - date.getTimezoneOffset() * 60_000)
  return adjusted.toISOString().slice(0, 16)
}

function relativeDateTime(days: number, hours = 0) {
  const date = new Date()
  date.setDate(date.getDate() + days)
  date.setHours(date.getHours() + hours)
  return localDateTime(date)
}

const initialHolds: Hold[] = [
  {
    id: 1,
    productId: 2,
    warehouseId: 1,
    qty: 2,
    serial: '',
    customerId: customers[0].id,
    customerName: String(customers[0].name),
    heldByUserId: mockSessionUser.id,
    heldByName: mockSessionUser.fullName,
    refType: 'MANUAL',
    refId: null,
    status: 'ACTIVE',
    expiresAt: relativeDateTime(2),
    createdAt: relativeDateTime(-1),
  },
  {
    id: 2,
    productId: 3,
    warehouseId: 2,
    qty: 1,
    serial: 'SN-KEY-0021',
    customerId: customers[1].id,
    customerName: String(customers[1].name),
    heldByUserId: 2,
    heldByName: 'Trần Thị Bình',
    refType: 'MANUAL',
    refId: null,
    status: 'ACTIVE',
    expiresAt: relativeDateTime(0, 8),
    createdAt: relativeDateTime(-1, -3),
  },
  {
    id: 3,
    productId: 2,
    warehouseId: 1,
    qty: 1,
    serial: 'SN-MOUSE-001',
    customerId: customers[2].id,
    customerName: String(customers[2].name),
    heldByUserId: 3,
    heldByName: 'Lê Quốc Cường',
    refType: 'EXPORT_SLIP',
    refId: 2,
    status: 'ACTIVE',
    expiresAt: relativeDateTime(0, 12),
    createdAt: relativeDateTime(-1, -5),
  },
  {
    id: 4,
    productId: 5,
    warehouseId: 3,
    qty: 1,
    serial: 'SN-SSD-0044',
    customerId: customers[3].id,
    customerName: String(customers[3].name),
    heldByUserId: 2,
    heldByName: 'Trần Thị Bình',
    refType: 'MANUAL',
    refId: null,
    status: 'RELEASED',
    expiresAt: relativeDateTime(1),
    createdAt: relativeDateTime(-4),
  },
  {
    id: 5,
    productId: 6,
    warehouseId: 2,
    qty: 1,
    serial: '',
    customerId: customers[4].id,
    customerName: String(customers[4].name),
    heldByUserId: 3,
    heldByName: 'Lê Quốc Cường',
    refType: 'MANUAL',
    refId: null,
    status: 'EXPIRED',
    expiresAt: relativeDateTime(-1),
    createdAt: relativeDateTime(-5),
  },
  {
    id: 6,
    productId: 4,
    warehouseId: 1,
    qty: 1,
    serial: 'SN-MON-0105',
    customerId: customers[5].id,
    customerName: String(customers[5].name),
    heldByUserId: mockSessionUser.id,
    heldByName: mockSessionUser.fullName,
    refType: 'MANUAL',
    refId: null,
    status: 'CONSUMED',
    expiresAt: relativeDateTime(2),
    createdAt: relativeDateTime(-2),
  },
]

function expirePastHolds(holds: Hold[]) {
  const currentTime = Date.now()
  return holds.map((hold) =>
    hold.status === 'ACTIVE' && hold.expiresAt && new Date(hold.expiresAt).getTime() <= currentTime
      ? { ...hold, status: 'EXPIRED' as const }
      : hold,
  )
}

function getProduct(productId: number) {
  return products.find((item) => item.id === productId)
}

function getAvailable(holds: Hold[], productId: number, warehouseId: number) {
  return getAvailableStock(productId, warehouseId, { holds })
}

type HoldStore = {
  holds: Hold[]
  create: (input: CreateHoldInput) => { error: string | null }
  extend: (id: number, expiresAt: string) => string | null
  release: (id: number) => string | null
  refreshExpired: () => void
}

export const useHoldStore = create<HoldStore>((set, get) => ({
  holds: initialHolds,
  create: (input) => {
    const holds = expirePastHolds(get().holds)
    const product = getProduct(input.productId)
    if (!product) return { error: 'Không tìm thấy sản phẩm đã chọn.' }
    if (!useWarehouseStore.getState().warehouses.some((warehouse) => warehouse.id === input.warehouseId && warehouse.status === 'ACTIVE')) {
      return { error: 'Vui lòng chọn kho hợp lệ.' }
    }
    if (getWarehouseTransactionLock(input.warehouseId)) {
      return { error: 'Kho đang khóa giao dịch để kiểm kê.' }
    }
    if (input.expiresAt) {
      const expiryTime = new Date(input.expiresAt).getTime()
      if (!Number.isFinite(expiryTime) || expiryTime <= Date.now()) {
        return { error: 'Hạn giữ phải sau thời điểm hiện tại.' }
      }
    }
    if (!Number.isInteger(input.qty) || input.qty < 1 || input.qty > 2_147_483_647) {
      return { error: 'Số lượng phải là số nguyên dương hợp lệ.' }
    }
    if (getAvailable(holds, input.productId, input.warehouseId) < input.qty) {
      return { error: `Kho không còn đủ tồn khả dụng. Tồn có thể giữ: ${getAvailable(holds, input.productId, input.warehouseId)}.` }
    }
    if (product.hasSerial && input.serials.length !== input.qty) {
      return { error: 'Số serial phải khớp với số lượng giữ.' }
    }
    if (!product.hasSerial && input.serials.length > 0) {
      return { error: 'Sản phẩm này không quản lý theo serial.' }
    }
    const existingSerials = new Set(
      holds
        .filter((hold) => hold.status === 'ACTIVE' && hold.warehouseId === input.warehouseId && hold.serial)
        .map((hold) => hold.serial.toLocaleLowerCase()),
    )
    if (input.serials.some((serial) => existingSerials.has(serial.toLocaleLowerCase()))) {
      return { error: 'Một hoặc nhiều serial đã được giữ tại kho này.' }
    }

    const expiry = input.expiresAt
      ? localDateTime(new Date(input.expiresAt))
      : relativeDateTime(3)
    const createdAt = localDateTime(new Date())
    const nextId = Math.max(0, ...holds.map((hold) => hold.id)) + 1
    const serials = product.hasSerial ? input.serials : ['']
    const created = serials.map((serial, index): Hold => ({
      id: nextId + index,
      productId: input.productId,
      warehouseId: input.warehouseId,
      qty: product.hasSerial ? 1 : input.qty,
      serial,
      customerId: input.customerId,
      customerName: input.customerName,
      heldByUserId: mockSessionUser.id,
      heldByName: mockSessionUser.fullName,
      refType: 'MANUAL',
      refId: null,
      status: 'ACTIVE',
      expiresAt: expiry,
      createdAt,
    }))
    set({ holds: [...created, ...holds] })
    return { error: null }
  },
  extend: (id, expiresAt) => {
    const holds = expirePastHolds(get().holds)
    const hold = holds.find((item) => item.id === id)
    if (!hold || hold.status !== 'ACTIVE' || hold.refType !== 'MANUAL') {
      return 'Chỉ có thể gia hạn lượt giữ thủ công còn hiệu lực.'
    }
    const nextExpiry = new Date(expiresAt).getTime()
    const nowTime = Date.now()
    if (!Number.isFinite(nextExpiry) || nextExpiry <= nowTime || (hold.expiresAt && nextExpiry <= new Date(hold.expiresAt).getTime())) {
      return 'Hạn mới phải sau thời điểm hiện tại và sau hạn đang giữ.'
    }
    set({
      holds: holds.map((item) => item.id === id
        ? { ...item, expiresAt: localDateTime(new Date(expiresAt)) }
        : item),
    })
    return null
  },
  release: (id) => {
    const holds = expirePastHolds(get().holds)
    const hold = holds.find((item) => item.id === id)
    if (!hold || hold.status !== 'ACTIVE' || hold.refType !== 'MANUAL') {
      return 'Chỉ có thể nhả lượt giữ thủ công còn hiệu lực.'
    }
    set({ holds: holds.map((item) => item.id === id ? { ...item, status: 'RELEASED' } : item) })
    return null
  },
  refreshExpired: () => set((state) => ({ holds: expirePastHolds(state.holds) })),
}))

export const holdProducts = products.map((product) => ({
  id: product.id,
  code: product.code,
  name: product.name,
  unit: String(product.unit),
  hasSerial: Boolean(product.hasSerial),
  stockAvailable: Number(product.stockAvailable),
}))

export const holdCustomers = customers.map((customer) => ({
  id: customer.id,
  name: String(customer.name),
}))

export const holdWarehouses = warehouseSeed

export function holdStatusLabel(status: HoldStatus) {
  return {
    ACTIVE: 'Đang giữ',
    RELEASED: 'Đã nhả',
    CONSUMED: 'Đã dùng',
    EXPIRED: 'Hết hạn',
  }[status]
}

export function holdReferenceLabel(refType: HoldRefType) {
  return {
    MANUAL: 'Thủ công',
    EXPORT_SLIP: 'Phiếu xuất',
    TRANSFER: 'Chuyển kho',
    RENTAL: 'Thuê / mượn',
  }[refType]
}

export function holdAvailable(holds: Hold[], productId: number, warehouseId: number) {
  return getAvailable(expirePastHolds(holds), productId, warehouseId)
}

registerStockAvailabilitySources({
  holds: () => useHoldStore.getState().holds,
})
