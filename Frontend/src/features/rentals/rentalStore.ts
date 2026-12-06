import { create } from 'zustand'
import { mockSessionUser } from '../auth/mockSession'
import { exportProducts } from '../exports/exportStore'
import { receiptPartners } from '../receipts/receiptStore'
import { useWarehouseStore, warehouseSeed } from '../warehouses/warehouseStore'

export type RentalType = 'RENT' | 'LOAN'
export type RentalStatus = 'ACTIVE' | 'PARTIAL_RETURNED' | 'RETURNED' | 'OVERDUE' | 'CANCELLED'
export type RentalPaymentStatus = 'UNPAID' | 'PARTIAL' | 'PAID'
export type RentalItemCondition = 'GOOD' | 'DAMAGED'

export type RentalItem = {
  id: number
  productId: number
  productCode: string
  productName: string
  unit: string
  hasSerial: boolean
  qty: number
  returnedQty: number
  dailyRate: number
  serials: string[]
  returnedSerials: string[]
}

export type RentalContract = {
  id: number
  code: string
  rentalType: RentalType
  warehouseId: number
  customerId: number
  customerName: string
  startDate: string
  dueDate: string
  status: RentalStatus
  depositAmount: number
  totalRent: number
  penaltyAmount: number
  paidAmount: number
  paymentStatus: RentalPaymentStatus
  note: string
  createdBy: string
  createdAt: string
  items: RentalItem[]
}

export type CreateRentalItemInput = {
  productId: number
  qty: number
  dailyRate: number
  serials: string[]
}

export type CreateRentalInput = {
  rentalType: RentalType
  warehouseId: number
  customerId: number
  startDate: string
  dueDate: string
  depositAmount: number
  note: string
  items: CreateRentalItemInput[]
}

export type RentalReturnLineInput = {
  itemId: number
  qty: number
  serials: string[]
  condition: RentalItemCondition
}

export type RentalReturnInput = {
  contractId: number
  returnWarehouseId: number
  returnDate: string
  penaltyAmount: number
  depositDeducted: number
  note: string
  items: RentalReturnLineInput[]
}

export type RentalReturn = RentalReturnInput & {
  id: number
  code: string
  overdueDays: number
  receivedBy: string
  createdAt: string
}

const products = exportProducts
const customers = receiptPartners.customers
const timestamp = (day: number, hour: number) =>
  `2026-11-${String(day).padStart(2, '0')}T${String(hour).padStart(2, '0')}:20:00`

function makeItem(
  contractId: number,
  productIndex: number,
  qty: number,
  dailyRate: number,
  serials: string[] = [],
  returnedQty = 0,
  returnedSerials: string[] = [],
): RentalItem {
  const product = products[productIndex]
  return {
    id: contractId * 100 + product.id,
    productId: product.id,
    productCode: product.code,
    productName: product.name,
    unit: product.unit,
    hasSerial: product.hasSerial,
    qty,
    returnedQty,
    dailyRate,
    serials,
    returnedSerials,
  }
}

const initialContracts: RentalContract[] = [
  {
    id: 1,
    code: 'PCT-2026-0001',
    rentalType: 'RENT',
    warehouseId: 1,
    customerId: customers[0].id,
    customerName: customers[0].name,
    startDate: '2026-11-25',
    dueDate: '2026-12-05',
    status: 'ACTIVE',
    depositAmount: 1_000_000,
    totalRent: 300_000,
    penaltyAmount: 0,
    paidAmount: 1_300_000,
    paymentStatus: 'PAID',
    note: 'Khách thuê thiết bị phục vụ sự kiện.',
    createdBy: 'Nguyễn Văn An',
    createdAt: timestamp(25, 9),
    items: [makeItem(1, 3, 2, 15_000, ['SN-MON-102', 'SN-MON-103'])],
  },
  {
    id: 2,
    code: 'PCM-2026-0002',
    rentalType: 'LOAN',
    warehouseId: 2,
    customerId: customers[1].id,
    customerName: customers[1].name,
    startDate: '2026-11-29',
    dueDate: '2026-12-01',
    status: 'ACTIVE',
    depositAmount: 500_000,
    totalRent: 0,
    penaltyAmount: 0,
    paidAmount: 0,
    paymentStatus: 'UNPAID',
    note: 'Mượn thiết bị dùng thử.',
    createdBy: 'Trần Thị Bình',
    createdAt: timestamp(29, 10),
    items: [makeItem(2, 2, 1, 0, ['SN-KEY-050'])],
  },
  {
    id: 3,
    code: 'PCT-2026-0003',
    rentalType: 'RENT',
    warehouseId: 1,
    customerId: customers[2].id,
    customerName: customers[2].name,
    startDate: '2026-11-12',
    dueDate: '2026-11-25',
    status: 'OVERDUE',
    depositAmount: 2_000_000,
    totalRent: 780_000,
    penaltyAmount: 0,
    paidAmount: 780_000,
    paymentStatus: 'PAID',
    note: 'Khách đã được nhắc hạn trả.',
    createdBy: 'Lê Quốc Cường',
    createdAt: timestamp(12, 14),
    items: [makeItem(3, 0, 3, 20_000)],
  },
  {
    id: 4,
    code: 'PCT-2026-0004',
    rentalType: 'RENT',
    warehouseId: 3,
    customerId: customers[3].id,
    customerName: customers[3].name,
    startDate: '2026-11-20',
    dueDate: '2026-12-03',
    status: 'PARTIAL_RETURNED',
    depositAmount: 1_500_000,
    totalRent: 1_040_000,
    penaltyAmount: 0,
    paidAmount: 1_500_000,
    paymentStatus: 'PARTIAL',
    note: '',
    createdBy: 'Đỗ Thanh Mai',
    createdAt: timestamp(20, 11),
    items: [makeItem(4, 1, 2, 40_000, ['SN-MOU-220', 'SN-MOU-221'], 1, ['SN-MOU-220'])],
  },
  {
    id: 5,
    code: 'PCM-2026-0005',
    rentalType: 'LOAN',
    warehouseId: 2,
    customerId: customers[4].id,
    customerName: customers[4].name,
    startDate: '2026-11-10',
    dueDate: '2026-11-17',
    status: 'RETURNED',
    depositAmount: 0,
    totalRent: 0,
    penaltyAmount: 0,
    paidAmount: 0,
    paymentStatus: 'UNPAID',
    note: '',
    createdBy: 'Nguyễn Văn An',
    createdAt: timestamp(10, 8),
    items: [makeItem(5, 0, 1, 0, [], 1)],
  },
]

function localDate(date = new Date()) {
  const adjusted = new Date(date.getTime() - date.getTimezoneOffset() * 60_000)
  return adjusted.toISOString().slice(0, 10)
}

function isValidDate(value: string) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(value)) return false
  const date = new Date(value)
  return Number.isFinite(date.getTime()) && date.toISOString().slice(0, 10) === value
}

function getStatus(contract: RentalContract): RentalStatus {
  if (contract.status === 'CANCELLED') return 'CANCELLED'
  const totalQty = contract.items.reduce((sum, item) => sum + item.qty, 0)
  const returnedQty = contract.items.reduce((sum, item) => sum + item.returnedQty, 0)
  if (returnedQty >= totalQty) return 'RETURNED'
  if (contract.dueDate < localDate()) return 'OVERDUE'
  return returnedQty > 0 ? 'PARTIAL_RETURNED' : 'ACTIVE'
}

function overdueDays(dueDate: string, returnDate: string) {
  const due = new Date(`${dueDate}T00:00:00`).getTime()
  const returned = new Date(`${returnDate}T00:00:00`).getTime()
  return Math.max(0, Math.floor((returned - due) / 86_400_000))
}

type RentalStore = {
  contracts: RentalContract[]
  returns: RentalReturn[]
  create: (input: CreateRentalInput) => { contract: RentalContract | null; error: string | null }
  processReturn: (input: RentalReturnInput) => string | null
  cancel: (id: number) => string | null
  refreshStatuses: () => void
}

export const useRentalStore = create<RentalStore>((set, get) => ({
  contracts: initialContracts,
  returns: [],
  create: (input) => {
    const activeSerials = new Set(get().contracts
      .filter((contract) => !['RETURNED', 'CANCELLED'].includes(getStatus(contract)))
      .flatMap((contract) => contract.items.flatMap((item) =>
        item.serials
          .filter((serial) => !item.returnedSerials.some((returned) => normalizeSerial(returned) === normalizeSerial(serial)))
          .map(normalizeSerial),
      )))
    const requestedSerials = new Set<string>()
    const normalizedItems: CreateRentalItemInput[] = []
    for (const item of input.items) {
      const product = products.find((candidate) => candidate.id === item.productId)
      if (!product || !Number.isInteger(item.qty) || item.qty < 1 ||
        !Number.isFinite(item.dailyRate) || item.dailyRate < 0) {
        return { contract: null, error: 'Sản phẩm, số lượng hoặc đơn giá thuê không hợp lệ.' }
      }
      const serials = item.serials.map((serial) => serial.trim()).filter(Boolean)
      if ((product.hasSerial && serials.length !== item.qty) || (!product.hasSerial && serials.length > 0)) {
        return { contract: null, error: 'Số serial phải khớp số lượng; sản phẩm không quản lý serial không được nhập serial.' }
      }
      for (const serial of serials) {
        const normalized = normalizeSerial(serial)
        if (requestedSerials.has(normalized)) {
          return { contract: null, error: 'Không thể dùng trùng serial trong cùng hợp đồng.' }
        }
        if (activeSerials.has(normalized)) {
          return { contract: null, error: `Serial ${serial} đang được giữ trong hợp đồng khác.` }
        }
        requestedSerials.add(normalized)
      }
      normalizedItems.push({ ...item, serials })
    }
    if (normalizedItems.length === 0) {
      return { contract: null, error: 'Hợp đồng cần ít nhất một sản phẩm.' }
    }
    const id = Math.max(0, ...get().contracts.map((contract) => contract.id)) + 1
    const items = normalizedItems.map((item, index): RentalItem => {
      const product = products.find((candidate) => candidate.id === item.productId)
      if (!product) throw new Error(`Unknown rental product id: ${item.productId}`)
      return {
        id: id * 100 + index + 1,
        productId: product.id,
        productCode: product.code,
        productName: product.name,
        unit: product.unit,
        hasSerial: product.hasSerial,
        qty: item.qty,
        returnedQty: 0,
        dailyRate: input.rentalType === 'LOAN' ? 0 : item.dailyRate,
        serials: item.serials,
        returnedSerials: [],
      }
    })
    const contract: RentalContract = {
      id,
      code: `${input.rentalType === 'RENT' ? 'PCT' : 'PCM'}-${new Date().getFullYear()}-${String(id).padStart(4, '0')}`,
      rentalType: input.rentalType,
      warehouseId: input.warehouseId,
      customerId: input.customerId,
      customerName: customers.find((customer) => customer.id === input.customerId)?.name ?? '',
      startDate: input.startDate,
      dueDate: input.dueDate,
      status: 'ACTIVE',
      depositAmount: input.depositAmount,
      totalRent: items.reduce((sum, item) => sum + item.qty * item.dailyRate * Math.max(1, Math.ceil(
        (new Date(`${input.dueDate}T00:00:00`).getTime() - new Date(`${input.startDate}T00:00:00`).getTime()) / 86_400_000,
      )), 0),
      penaltyAmount: 0,
      paidAmount: 0,
      paymentStatus: 'UNPAID',
      note: input.note.trim(),
      createdBy: mockSessionUser.fullName,
      createdAt: new Date().toISOString(),
      items,
    }
    set((state) => ({ contracts: [contract, ...state.contracts] }))
    return { contract, error: null }
  },
  processReturn: (input) => {
    const contract = get().contracts.find((item) => item.id === input.contractId)
    if (!contract || ['RETURNED', 'CANCELLED'].includes(getStatus(contract))) {
      return 'Hợp đồng không tồn tại hoặc đã đóng.'
    }
    if (!useWarehouseStore.getState().warehouses.some((warehouse) => warehouse.id === input.returnWarehouseId && warehouse.status === 'ACTIVE')) {
      return 'Vui lòng chọn kho nhận trả hợp lệ.'
    }
    if (!input.items.length || !Number.isFinite(input.penaltyAmount) || input.penaltyAmount < 0 ||
      !Number.isFinite(input.depositDeducted) || input.depositDeducted < 0) {
      return 'Thông tin trả hàng hoặc số tiền không hợp lệ.'
    }
    if (!isValidDate(input.returnDate) ||
      input.returnDate < contract.startDate || input.returnDate > localDate()) {
      return 'Ngày nhận trả phải nằm từ ngày bắt đầu đến hôm nay.'
    }
    const alreadyDeducted = get().returns
      .filter((record) => record.contractId === contract.id)
      .reduce((sum, record) => sum + record.depositDeducted, 0)
    if (alreadyDeducted + input.depositDeducted > contract.depositAmount) {
      return 'Số tiền khấu trừ vượt quá tiền cọc còn lại.'
    }
    const returnedItems = new Set<number>()
    for (const returned of input.items) {
      const item = contract.items.find((candidate) => candidate.id === returned.itemId)
      if (!item || returnedItems.has(item.id) || !Number.isInteger(returned.qty) || returned.qty < 1 ||
        returned.qty > item.qty - item.returnedQty) {
        return 'Số lượng trả phải lớn hơn 0 và không vượt quá số lượng còn giữ.'
      }
      if (!['GOOD', 'DAMAGED'].includes(returned.condition)) {
        return 'Tình trạng hàng trả không hợp lệ.'
      }
      if (item.hasSerial) {
        if (returned.serials.length !== returned.qty) return 'Số serial trả phải khớp với số lượng trả.'
        const remainingSerials = new Set(item.serials
          .filter((serial) => !item.returnedSerials.some((returnedSerial) => normalizeSerial(returnedSerial) === normalizeSerial(serial)))
          .map(normalizeSerial))
        const normalizedReturned = returned.serials.map((serial) => normalizeSerial(serial))
        if (normalizedReturned.some((serial) => !remainingSerials.has(serial)) ||
          new Set(normalizedReturned).size !== normalizedReturned.length) {
          return 'Serial trả không thuộc hợp đồng hoặc đã được trả trước đó.'
        }
      } else if (returned.serials.length) {
        return 'Sản phẩm này không quản lý theo serial.'
      }
      returnedItems.add(item.id)
    }

    const returnId = Math.max(0, ...get().returns.map((item) => item.id)) + 1
    const returnRecord: RentalReturn = {
      ...input,
      id: returnId,
      code: `PTH-${new Date().getFullYear()}-${String(returnId).padStart(4, '0')}`,
      overdueDays: overdueDays(contract.dueDate, input.returnDate),
      receivedBy: mockSessionUser.fullName,
      createdAt: new Date().toISOString(),
    }
    set((state) => {
      const updatedContract = {
        ...contract,
        penaltyAmount: contract.penaltyAmount + input.penaltyAmount,
        items: contract.items.map((rentalItem) => {
          const returned = input.items.find((line) => line.itemId === rentalItem.id)
          return returned
            ? {
                ...rentalItem,
                returnedQty: rentalItem.returnedQty + returned.qty,
                returnedSerials: [...rentalItem.returnedSerials, ...returned.serials],
              }
            : rentalItem
        }),
      }
      const contractWithStatus: RentalContract = { ...updatedContract, status: getStatus(updatedContract) }
      return {
        returns: [returnRecord, ...state.returns],
        contracts: state.contracts.map((item) => item.id === contract.id ? contractWithStatus : item),
      }
    })
    return null
  },
  cancel: (id) => {
    const contract = get().contracts.find((item) => item.id === id)
    if (!contract || getStatus(contract) !== 'ACTIVE' || contract.items.some((item) => item.returnedQty > 0)) {
      return 'Chỉ có thể hủy hợp đồng đang hoạt động và chưa phát sinh trả hàng.'
    }
    set((state) => ({
      contracts: state.contracts.map((item) => item.id === id ? { ...item, status: 'CANCELLED' } : item),
    }))
    return null
  },
  refreshStatuses: () => set((state) => ({
    contracts: state.contracts.map((contract) => ({ ...contract, status: getStatus(contract) })),
  })),
}))

export const rentalCustomers = customers
export const rentalWarehouses = warehouseSeed

export function rentalProducts(warehouseId: number, contracts: RentalContract[] = useRentalStore.getState().contracts) {
  const returns = useRentalStore.getState().returns
  return products.map((product) => {
    const movement = contracts.reduce((total, contract) => {
      if (contract.status === 'CANCELLED') return total
      const contractReturns = returns.filter((record) => record.contractId === contract.id)
      return total + contract.items
        .filter((item) => item.productId === product.id)
        .reduce((itemMovement, item) => {
          const recordedLines = contractReturns.flatMap((record) =>
            record.items.filter((line) => line.itemId === item.id).map((line) => ({
              line,
              returnWarehouseId: record.returnWarehouseId,
            })),
          )
          const recordedQty = recordedLines.reduce((sum, entry) => sum + entry.line.qty, 0)
          const legacyReturnedQty = Math.max(0, item.returnedQty - recordedQty)
          const sourceRemoval = item.qty - legacyReturnedQty
          const sourceMovement = contract.warehouseId === warehouseId ? -sourceRemoval : 0
          const returnedMovement = recordedLines.reduce((sum, entry) =>
            sum + (entry.returnWarehouseId === warehouseId && entry.line.condition === 'GOOD' ? entry.line.qty : 0),
          0)
          return itemMovement + sourceMovement + returnedMovement
        }, 0)
    }, 0)

    return {
      id: product.id,
      code: product.code,
      name: product.name,
      unit: product.unit,
      hasSerial: product.hasSerial,
      available: Math.max(0, (product.availableByWarehouse[warehouseId] ?? 0) + movement),
    }
  })
}

export function rentalStatus(contract: RentalContract) {
  return getStatus(contract)
}

export function rentalStatusLabel(status: RentalStatus) {
  return {
    ACTIVE: 'Đang thuê/mượn',
    PARTIAL_RETURNED: 'Trả một phần',
    RETURNED: 'Đã trả',
    OVERDUE: 'Quá hạn',
    CANCELLED: 'Đã hủy',
  }[status]
}

export function rentalTypeLabel(type: RentalType) {
  return type === 'RENT' ? 'Thuê' : 'Mượn'
}

export function rentalDaysUntil(dueDate: string, currentDate = localDate()) {
  return Math.ceil((new Date(`${dueDate}T00:00:00`).getTime() - new Date(`${currentDate}T00:00:00`).getTime()) / 86_400_000)
}

export function rentalRemainingQty(item: RentalItem) {
  return item.qty - item.returnedQty
}

export function rentalOverdueDays(dueDate: string, returnDate = localDate()) {
  return overdueDays(dueDate, returnDate)
}

function normalizeSerial(serial: string) {
  return serial.trim().toLocaleLowerCase('en-US')
}
