import { create } from 'zustand'
import { mockSessionUser } from '../auth/mockSession'
import { catalogConfigs } from '../catalog/catalogData'
import { stockAt } from '../inventory/mockInventory'
import { useWarehouseStore, warehouseSeed } from '../warehouses/warehouseStore'

export type StocktakeStatus = 'DRAFT' | 'COUNTING' | 'PENDING_APPROVAL' | 'COMPLETED' | 'CANCELLED'

export type StocktakeItem = {
  productId: number
  productCode: string
  productName: string
  unit: string
  hasSerial: boolean
  systemQty: number
  actualQty: number | null
  scannedSerials: string[]
  note: string
}

export type Stocktake = {
  id: number
  code: string
  warehouseId: number
  status: StocktakeStatus
  lockTransactions: boolean
  createdByUserId: number
  createdBy: string
  approvedBy: string | null
  startedAt: string | null
  completedAt: string | null
  createdAt: string
  note: string
  items: StocktakeItem[]
}

export type CreateStocktakeInput = {
  warehouseId: number
  productIds: number[]
  lockTransactions: boolean
  note: string
}

export type CountedStocktakeItem = {
  productId: number
  actualQty: number | null
  scannedSerials: string[]
  note: string
}

type StocktakeStore = {
  stocktakes: Stocktake[]
  create: (input: CreateStocktakeInput) => { record: Stocktake | null; error: string | null }
  saveCounts: (id: number, items: CountedStocktakeItem[]) => string | null
  submit: (id: number) => string | null
  approve: (id: number) => string | null
  cancel: (id: number) => string | null
}

const products = catalogConfigs.products.seed
const INT_MAX = 2_147_483_647

function createSnapshot(productIds: number[], warehouseId: number): StocktakeItem[] {
  return productIds.flatMap((id) => {
    const product = products.find((item) => item.id === id)
    if (!product) return []
    return [{
      productId: product.id,
      productCode: product.code,
      productName: product.name,
      unit: String(product.unit),
      hasSerial: Boolean(product.hasSerial),
      systemQty: stockAt(product.id, warehouseId),
      actualQty: null,
      scannedSerials: [],
      note: '',
    }]
  })
}

function countDifference(items: StocktakeItem[]) {
  return items.reduce((total, item) => total + (item.actualQty === null ? 0 : item.actualQty - item.systemQty), 0)
}

function makeInitialStocktakes(): Stocktake[] {
  const now = new Date()
  const createdAt = (daysAgo: number) => {
    const date = new Date(now)
    date.setDate(date.getDate() - daysAgo)
    return date.toISOString()
  }
  const allProductIds = products.map((product) => product.id)
  const completedItems = createSnapshot(allProductIds.slice(0, 5), 1).map((item, index) => ({
    ...item,
    actualQty: item.systemQty + (index === 0 ? 1 : index === 2 ? -1 : 0),
    scannedSerials: item.hasSerial ? Array.from({ length: item.systemQty + (index === 2 ? -1 : 0) }, (_, serialIndex) => `SN-${item.productCode}-${serialIndex + 1}`) : [],
  }))
  const countingItems = createSnapshot(allProductIds.slice(0, 7), 2).map((item, index) => ({
    ...item,
    actualQty: index < 3 ? item.systemQty + (index === 1 ? -1 : 0) : null,
    scannedSerials: item.hasSerial && index < 3 ? Array.from({ length: item.systemQty + (index === 1 ? -1 : 0) }, (_, serialIndex) => `SN-${item.productCode}-${serialIndex + 1}`) : [],
  }))
  const pendingItems = createSnapshot(allProductIds.slice(0, 4), 3).map((item, index) => ({
    ...item,
    actualQty: item.systemQty + (index === 0 ? 1 : index === 2 ? 2 : 0),
    scannedSerials: item.hasSerial ? Array.from({ length: item.systemQty + (index === 2 ? 2 : 0) }, (_, serialIndex) => `SN-${item.productCode}-P${serialIndex + 1}`) : [],
  }))

  return [
    {
      id: 3,
      code: 'PKK-2026-0003',
      warehouseId: 1,
      status: 'COMPLETED',
      lockTransactions: false,
      createdByUserId: 2,
      createdBy: 'Nguyễn Văn An',
      approvedBy: 'Trần Thị Bình',
      startedAt: createdAt(5),
      completedAt: createdAt(4),
      createdAt: createdAt(5),
      note: 'Kiểm kê định kỳ tháng 11.',
      items: completedItems,
    },
    {
      id: 2,
      code: 'PKK-2026-0002',
      warehouseId: 2,
      status: 'PENDING_APPROVAL',
      lockTransactions: true,
      createdByUserId: 2,
      createdBy: 'Lê Quốc Cường',
      approvedBy: null,
      startedAt: createdAt(2),
      completedAt: null,
      createdAt: createdAt(2),
      note: 'Kiểm kê khu vực lưu trữ.',
      items: pendingItems,
    },
    {
      id: 1,
      code: 'PKK-2026-0001',
      warehouseId: 3,
      status: 'COUNTING',
      lockTransactions: false,
      createdByUserId: mockSessionUser.id,
      createdBy: mockSessionUser.fullName,
      approvedBy: null,
      startedAt: createdAt(1),
      completedAt: null,
      createdAt: createdAt(1),
      note: 'Đối chiếu một số mặt hàng.',
      items: countingItems,
    },
  ]
}

export const useStocktakeStore = create<StocktakeStore>((set, get) => ({
  stocktakes: makeInitialStocktakes(),
  create: (input) => {
    if (!useWarehouseStore.getState().warehouses.some((warehouse) => warehouse.id === input.warehouseId && warehouse.status === 'ACTIVE')) {
      return { record: null, error: 'Vui lòng chọn kho hợp lệ.' }
    }
    const productIds = [...new Set(input.productIds)]
    if (productIds.some((id) => !products.some((product) => product.id === id))) {
      return { record: null, error: 'Danh sách có sản phẩm không hợp lệ.' }
    }
    if (get().stocktakes.some((item) =>
      item.warehouseId === input.warehouseId && ['DRAFT', 'COUNTING', 'PENDING_APPROVAL'].includes(item.status),
    )) {
      return { record: null, error: 'Kho đã có phiếu kiểm kê chưa hoàn tất.' }
    }

    const id = Math.max(0, ...get().stocktakes.map((item) => item.id)) + 1
    const now = new Date().toISOString()
    const record: Stocktake = {
      id,
      code: `PKK-${new Date().getFullYear()}-${String(id).padStart(4, '0')}`,
      warehouseId: input.warehouseId,
      status: 'DRAFT',
      lockTransactions: input.lockTransactions,
      createdByUserId: mockSessionUser.id,
      createdBy: mockSessionUser.fullName,
      approvedBy: null,
      startedAt: null,
      completedAt: null,
      createdAt: now,
      note: input.note.trim(),
      items: createSnapshot(productIds.length ? productIds : products.map((product) => product.id), input.warehouseId),
    }
    set((state) => ({ stocktakes: [record, ...state.stocktakes] }))
    return { record, error: null }
  },
  saveCounts: (id, inputs) => {
    const record = get().stocktakes.find((item) => item.id === id)
    if (!record || !['DRAFT', 'COUNTING'].includes(record.status)) {
      return 'Chỉ có thể cập nhật số đếm khi phiếu đang ở trạng thái nháp hoặc đang kiểm kê.'
    }
    const inputByProduct = new Map(inputs.map((item) => [item.productId, item]))
    if (inputByProduct.size !== inputs.length || inputs.some((item) => !record.items.some((line) => line.productId === item.productId))) {
      return 'Danh sách sản phẩm kiểm đếm không hợp lệ.'
    }

    const serialSet = new Set<string>()
    const nextItems = record.items.map((line) => {
      const input = inputByProduct.get(line.productId)
      if (!input) return line
      if (input.actualQty !== null && (!Number.isInteger(input.actualQty) || input.actualQty < 0 || input.actualQty > INT_MAX)) {
        return null
      }
      if (!line.hasSerial && input.scannedSerials.length) return null
      if (line.hasSerial && input.actualQty !== null && input.scannedSerials.length !== input.actualQty) return null
      for (const serial of input.scannedSerials) {
        const normalized = serial.trim().toLocaleLowerCase()
        if (!normalized || serialSet.has(normalized)) return null
        serialSet.add(normalized)
      }
      return {
        ...line,
        actualQty: input.actualQty,
        scannedSerials: input.scannedSerials.map((serial) => serial.trim()),
        note: input.note.trim(),
      }
    })
    if (nextItems.some((item) => item === null)) {
      return 'Số lượng phải là số nguyên không âm; với sản phẩm có serial, số serial phải khớp số lượng và không trùng.'
    }

    const items = nextItems.filter((item): item is StocktakeItem => item !== null)
    const hasCount = items.some((item) => item.actualQty !== null)
    set((state) => ({
      stocktakes: state.stocktakes.map((item) => item.id === id
        ? {
            ...item,
            items,
            status: hasCount ? 'COUNTING' : 'DRAFT',
            startedAt: hasCount ? item.startedAt ?? new Date().toISOString() : item.startedAt,
          }
        : item),
    }))
    return null
  },
  submit: (id) => {
    const record = get().stocktakes.find((item) => item.id === id)
    if (!record || !['DRAFT', 'COUNTING'].includes(record.status)) {
      return 'Chỉ có thể gửi duyệt phiếu nháp hoặc đang kiểm kê.'
    }
    if (record.items.some((item) => item.actualQty === null)) {
      return 'Cần nhập số đếm cho tất cả sản phẩm trước khi gửi duyệt.'
    }
    set((state) => ({
      stocktakes: state.stocktakes.map((item) => item.id === id
        ? { ...item, status: 'PENDING_APPROVAL' }
        : item),
    }))
    return null
  },
  approve: (id) => {
    const record = get().stocktakes.find((item) => item.id === id)
    if (!record || record.status !== 'PENDING_APPROVAL') return 'Chỉ có thể duyệt phiếu đang chờ duyệt.'
    if (!mockSessionUser.roles.includes('MANAGER')) return 'Chỉ quản lý mới được duyệt phiếu kiểm kê.'
    if (record.createdByUserId === mockSessionUser.id) return 'Người lập phiếu không được tự duyệt.'
    set((state) => ({
      stocktakes: state.stocktakes.map((item) => item.id === id
        ? {
            ...item,
            status: 'COMPLETED',
            lockTransactions: false,
            approvedBy: mockSessionUser.fullName,
            completedAt: new Date().toISOString(),
          }
        : item),
    }))
    return null
  },
  cancel: (id) => {
    const record = get().stocktakes.find((item) => item.id === id)
    if (!record || ['COMPLETED', 'CANCELLED'].includes(record.status)) {
      return 'Không thể hủy phiếu đã hoàn tất hoặc đã hủy.'
    }
    set((state) => ({
      stocktakes: state.stocktakes.map((item) => item.id === id
        ? { ...item, status: 'CANCELLED', lockTransactions: false }
        : item),
    }))
    return null
  },
}))

export const stocktakeWarehouses = warehouseSeed
export function selectWarehouseTransactionLock(stocktakes: Stocktake[], warehouseId: number) {
  return stocktakes.find((item) =>
    item.warehouseId === warehouseId &&
    item.lockTransactions &&
    ['DRAFT', 'COUNTING', 'PENDING_APPROVAL'].includes(item.status),
  ) ?? null
}

export function getWarehouseTransactionLock(warehouseId: number) {
  return selectWarehouseTransactionLock(useStocktakeStore.getState().stocktakes, warehouseId)
}

export const stocktakeProducts = products.map((product) => ({
  id: product.id,
  code: product.code,
  name: product.name,
  unit: String(product.unit),
  hasSerial: Boolean(product.hasSerial),
}))

export function stocktakeStatusLabel(status: StocktakeStatus) {
  return {
    DRAFT: 'Nháp',
    COUNTING: 'Đang kiểm kê',
    PENDING_APPROVAL: 'Chờ duyệt',
    COMPLETED: 'Hoàn tất',
    CANCELLED: 'Đã hủy',
  }[status]
}

export function stocktakeDifference(item: StocktakeItem) {
  return item.actualQty === null ? null : item.actualQty - item.systemQty
}

export function stocktakeTotalDifference(items: StocktakeItem[]) {
  return countDifference(items)
}
