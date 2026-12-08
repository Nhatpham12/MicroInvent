import { create } from 'zustand'
import { mockSessionUser } from '../auth/mockSession'
import { useExportStore } from '../exports/exportStore'
import { getWarehouseTransactionLock } from '../stocktakes/stocktakeStore'
import { useWarehouseStore, warehouseSeed } from '../warehouses/warehouseStore'

export type SalesReturnType = 'RETURN' | 'EXCHANGE_HIGHER_EQUAL' | 'EXCHANGE_LOWER'
export type SalesReturnStatus = 'DRAFT' | 'COMPLETED' | 'CANCELLED'
export type SalesReturnCondition = 'GOOD' | 'DAMAGED'

export type SalesReturnLine = {
  exportLineIndex: number
  productId: number
  productCode: string
  productName: string
  unit: string
  hasSerial: boolean
  qty: number
  serials: string[]
  condition: SalesReturnCondition
}

export type SalesReturnRecord = {
  id: number
  code: string
  exportSlipId: number
  returnWarehouseId: number
  returnType: SalesReturnType
  daysSinceDelivery: number
  feeRate: number
  feeAmount: number
  refundAmount: number
  newExportSlipId: number | null
  status: SalesReturnStatus
  reason: string
  createdBy: string
  createdAt: string
  lines: SalesReturnLine[]
}

export type CreateSalesReturnInput = Omit<
  SalesReturnRecord,
  'id' | 'code' | 'status' | 'createdBy' | 'createdAt'
>

const initialReturns: SalesReturnRecord[] = [
  {
    id: 1,
    code: 'PDT-2026-0001',
    exportSlipId: 4,
    returnWarehouseId: 2,
    returnType: 'RETURN',
    daysSinceDelivery: 2,
    feeRate: 0,
    feeAmount: 0,
    refundAmount: 0,
    newExportSlipId: null,
    status: 'COMPLETED',
    reason: 'Khách trả lại một sản phẩm do không còn nhu cầu.',
    createdBy: 'Nguyễn Văn An',
    createdAt: '2026-11-25T10:15:00',
    lines: [{
      exportLineIndex: 0,
      productId: 1,
      productCode: 'SP-0001',
      productName: 'Cáp HDMI 2m',
      unit: 'Bộ',
      hasSerial: false,
      qty: 1,
      serials: [],
      condition: 'GOOD',
    }],
  },
  {
    id: 2,
    code: 'PDT-2026-0002',
    exportSlipId: 4,
    returnWarehouseId: 1,
    returnType: 'EXCHANGE_LOWER',
    daysSinceDelivery: 4,
    feeRate: 0,
    feeAmount: 0,
    refundAmount: 0,
    newExportSlipId: null,
    status: 'DRAFT',
    reason: 'Đổi sang sản phẩm có giá trị thấp hơn.',
    createdBy: 'Trần Thị Bình',
    createdAt: '2026-11-28T14:30:00',
    lines: [{
      exportLineIndex: 0,
      productId: 1,
      productCode: 'SP-0001',
      productName: 'Cáp HDMI 2m',
      unit: 'Bộ',
      hasSerial: false,
      qty: 1,
      serials: [],
      condition: 'GOOD',
    }],
  },
]

type SalesReturnStore = {
  returns: SalesReturnRecord[]
  create: (input: CreateSalesReturnInput) => { record: SalesReturnRecord | null; error: string | null }
  complete: (id: number) => string | null
  cancel: (id: number) => string | null
}

function getSourceSlip(id: number) {
  return useExportStore.getState().slips.find((slip) => slip.id === id)
}

function alreadyReturnedQuantity(returnRecords: SalesReturnRecord[], exportSlipId: number, exportLineIndex: number) {
  return returnRecords
    .filter((record) => record.exportSlipId === exportSlipId && record.status === 'COMPLETED')
    .flatMap((record) => record.lines)
    .filter((line) => line.exportLineIndex === exportLineIndex)
    .reduce((sum, line) => sum + line.qty, 0)
}

export const useSalesReturnStore = create<SalesReturnStore>((set, get) => ({
  returns: initialReturns,
  create: (input) => {
    const sourceSlip = getSourceSlip(input.exportSlipId)
    if (!sourceSlip || sourceSlip.status !== 'EXPORTED') {
      return { record: null, error: 'Chỉ có thể lập phiếu từ phiếu xuất đã giao hàng.' }
    }
    if (!useWarehouseStore.getState().warehouses.some((warehouse) => warehouse.id === input.returnWarehouseId && warehouse.status === 'ACTIVE')) {
      return { record: null, error: 'Vui lòng chọn kho nhận trả hợp lệ.' }
    }
    if (!input.lines.length) return { record: null, error: 'Chọn ít nhất một sản phẩm khách trả.' }

    const lines: SalesReturnLine[] = []
    const uniqueLineIndexes = new Set<number>()
    const uniqueSerials = new Set<string>()
    for (const inputLine of input.lines) {
      const sourceLine = sourceSlip.lines[inputLine.exportLineIndex]
      if (!sourceLine || uniqueLineIndexes.has(inputLine.exportLineIndex) ||
        !Number.isInteger(inputLine.qty) || inputLine.qty < 1 ||
        inputLine.qty > sourceLine.qty - alreadyReturnedQuantity(get().returns, sourceSlip.id, inputLine.exportLineIndex)) {
        return { record: null, error: 'Số lượng trả phải lớn hơn 0 và không vượt quá số lượng chưa trả.' }
      }
      if (sourceLine.hasSerial && inputLine.serials.length !== inputLine.qty) {
        return { record: null, error: 'Số serial trả phải khớp với số lượng.' }
      }
      if (!sourceLine.hasSerial && inputLine.serials.length) {
        return { record: null, error: 'Sản phẩm này không quản lý theo serial.' }
      }
      if (sourceLine.hasSerial) {
        const sourceSerials = new Set(sourceLine.serials.map((serial) => serial.toLocaleLowerCase()))
        if (inputLine.serials.some((serial) => !sourceSerials.has(serial.toLocaleLowerCase()))) {
          return { record: null, error: 'Serial trả không thuộc phiếu xuất gốc.' }
        }
      }
      for (const serial of inputLine.serials) {
        const normalized = serial.toLocaleLowerCase()
        if (uniqueSerials.has(normalized)) {
          return { record: null, error: 'Không thể trả trùng serial trong cùng một phiếu.' }
        }
        uniqueSerials.add(normalized)
      }
      uniqueLineIndexes.add(inputLine.exportLineIndex)
      lines.push({
        exportLineIndex: inputLine.exportLineIndex,
        productId: sourceLine.productId,
        productCode: sourceLine.productCode,
        productName: sourceLine.productName,
        unit: sourceLine.unit,
        hasSerial: sourceLine.hasSerial,
        qty: inputLine.qty,
        serials: inputLine.serials,
        condition: inputLine.condition,
      })
    }

    if (input.returnType !== 'RETURN' || input.newExportSlipId !== null) {
      return { record: null, error: 'Luồng đổi hàng chưa hỗ trợ tạo phiếu xuất hàng đổi.' }
    }
    if (!Number.isInteger(input.daysSinceDelivery) || input.daysSinceDelivery < 0 ||
      input.feeRate !== 0 || input.feeAmount !== 0 || input.refundAmount !== 0) {
      return { record: null, error: 'Chưa thể ghi nhận phí hoặc tiền hoàn khi chính sách đổi/trả chưa được xác nhận.' }
    }

    const id = Math.max(0, ...get().returns.map((item) => item.id)) + 1
    const record: SalesReturnRecord = {
      ...input,
      id,
      code: `PDT-${new Date().getFullYear()}-${String(id).padStart(4, '0')}`,
      status: 'DRAFT',
      createdBy: mockSessionUser.fullName,
      createdAt: new Date().toISOString(),
      lines,
    }
    set((state) => ({ returns: [record, ...state.returns] }))
    return { record, error: null }
  },
  complete: (id) => {
    const record = get().returns.find((item) => item.id === id)
    if (!record || record.status !== 'DRAFT') return 'Chỉ có thể hoàn tất phiếu trả đang ở trạng thái nháp.'
    const sourceSlip = getSourceSlip(record.exportSlipId)
    if (!sourceSlip || sourceSlip.status !== 'EXPORTED') return 'Phiếu xuất gốc không còn đủ điều kiện trả hàng.'
    if (getWarehouseTransactionLock(record.returnWarehouseId)) {
      return 'Kho đang khóa giao dịch để kiểm kê.'
    }
    for (const line of record.lines) {
      const sourceLine = sourceSlip.lines[line.exportLineIndex]
      if (!sourceLine || line.qty > sourceLine.qty - alreadyReturnedQuantity(get().returns, sourceSlip.id, line.exportLineIndex)) {
        return 'Số lượng trả đã vượt quá số lượng chưa được trả của phiếu gốc.'
      }
      if (line.hasSerial) {
        const previouslyReturned = new Set(
          get().returns
            .filter((item) => item.status === 'COMPLETED' && item.exportSlipId === sourceSlip.id)
            .flatMap((item) => item.lines)
            .filter((item) => item.exportLineIndex === line.exportLineIndex)
            .flatMap((item) => item.serials.map((serial) => serial.toLocaleLowerCase())),
        )
        if (line.serials.some((serial) => previouslyReturned.has(serial.toLocaleLowerCase()))) {
          return 'Một hoặc nhiều serial đã được trả trong phiếu khác.'
        }
      }
    }
    set((state) => ({
      returns: state.returns.map((item) => item.id === id ? { ...item, status: 'COMPLETED' } : item),
    }))
    return null
  },
  cancel: (id) => {
    const record = get().returns.find((item) => item.id === id)
    if (!record || record.status !== 'DRAFT') return 'Chỉ có thể hủy phiếu trả đang ở trạng thái nháp.'
    set((state) => ({
      returns: state.returns.map((item) => item.id === id ? { ...item, status: 'CANCELLED' } : item),
    }))
    return null
  },
}))

export const salesReturnWarehouses = warehouseSeed

export function salesReturnRemainingQty(returns: SalesReturnRecord[], exportSlipId: number, exportLineIndex: number, originalQty: number) {
  return Math.max(0, originalQty - alreadyReturnedQuantity(returns, exportSlipId, exportLineIndex))
}

export function salesReturnStatusLabel(status: SalesReturnStatus) {
  return {
    DRAFT: 'Nháp',
    COMPLETED: 'Hoàn tất',
    CANCELLED: 'Đã hủy',
  }[status]
}

export function salesReturnTypeLabel(type: SalesReturnType) {
  return {
    RETURN: 'Trả hàng',
    EXCHANGE_HIGHER_EQUAL: 'Đổi hàng (giá trị bằng/cao hơn)',
    EXCHANGE_LOWER: 'Đổi hàng (giá trị thấp hơn)',
  }[type]
}
