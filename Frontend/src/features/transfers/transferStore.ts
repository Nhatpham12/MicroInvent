import { create } from 'zustand'
import { mockSessionUser } from '../auth/mockSession'
import { exportProducts } from '../exports/exportStore'
import { holdAvailable, useHoldStore } from '../holds/holdStore'
import { getWarehouseTransactionLock } from '../stocktakes/stocktakeStore'
import { useWarehouseStore, warehouseSeed } from '../warehouses/warehouseStore'

export type TransferStatus =
  | 'DRAFT'
  | 'PENDING'
  | 'APPROVED'
  | 'IN_TRANSIT'
  | 'RECEIVED'
  | 'DISCREPANCY'
  | 'COMPLETED'
  | 'CANCELLED'

export type TransferShippingMethod = 'INTERNAL' | 'CARRIER'

export type TransferLine = {
  id: number
  productId: number
  productCode: string
  productName: string
  unit: string
  hasSerial: boolean
  qtySent: number
  qtyReceived: number | null
  serialsSent: string[]
  serialsReceived: string[]
  conditionNote: string
}

export type TransferDiscrepancyType = 'MISSING' | 'DAMAGED' | 'EXCESS'
export type TransferDiscrepancyResolution = 'RESEND' | 'LOSS' | 'RETURN_TO_SOURCE'

export type TransferDiscrepancy = {
  id: string
  lineId: number
  type: TransferDiscrepancyType
  qty: number
  serials: string[]
  resolution: TransferDiscrepancyResolution | null
}

export type TransferSlip = {
  id: number
  code: string
  fromWarehouseId: number
  toWarehouseId: number
  status: TransferStatus
  createdBy: string
  approvedBy: string
  shippedBy: string
  receivedBy: string
  shippedAt: string | null
  expectedDate: string
  receivedAt: string | null
  shippingMethod: TransferShippingMethod
  trackingNo: string
  shippingCost: number
  totalValue: number
  reason: string
  rejectReason: string
  note: string
  createdAt: string
  lines: TransferLine[]
  discrepancies: TransferDiscrepancy[]
}

export type TransferLineInput = {
  productId: number
  qtySent: number
  serialsSent: string[]
}

export type CreateTransferInput = {
  fromWarehouseId: number
  toWarehouseId: number
  expectedDate: string
  shippingMethod: TransferShippingMethod
  trackingNo: string
  shippingCost: number
  reason: string
  note: string
  lines: TransferLineInput[]
  submitForApproval: boolean
}

export type ReceiveTransferLineInput = {
  lineId: number
  qtyReceived: number
  serialsReceived: string[]
  qtyDamaged?: number
  serialsDamaged?: string[]
}

const products = exportProducts
const transferApprovalThreshold = 0
const timestamp = (day: number, hour: number) =>
  `2026-11-${String(day).padStart(2, '0')}T${String(hour).padStart(2, '0')}:15:00`

function makeLine(
  productIndex: number,
  qtySent: number,
  lineId: number,
  serialsSent: string[] = [],
  qtyReceived: number | null = null,
): TransferLine {
  const product = products[productIndex]
  return {
    id: lineId,
    productId: product.id,
    productCode: product.code,
    productName: product.name,
    unit: product.unit,
    hasSerial: product.hasSerial,
    qtySent,
    qtyReceived,
    serialsSent,
    serialsReceived: [],
    conditionNote: '',
  }
}

function isManager() {
  return mockSessionUser.roles.some((role) => ['ADMIN', 'MANAGER'].includes(role))
}

function isWarehouseLocked(warehouseId: number) {
  return Boolean(getWarehouseTransactionLock(warehouseId))
}

function getTransferAvailable(
  productId: number,
  warehouseId: number,
  transfers: TransferSlip[],
  excludeTransferId?: number,
): number {
  const heldByManualOrExport = holdAvailable(useHoldStore.getState().holds, productId, warehouseId)
  const reservedByTransfers = transfers
    .filter((transfer) =>
      transfer.id !== excludeTransferId &&
      transfer.fromWarehouseId === warehouseId &&
      ['PENDING', 'APPROVED', 'IN_TRANSIT'].includes(transfer.status),
    )
    .reduce((total, transfer) => total + transfer.lines
      .filter((line) => line.productId === productId)
      .reduce((quantity, line) => quantity + line.qtySent, 0), 0)
  return Math.max(0, heldByManualOrExport - reservedByTransfers)
}

function validateTransferInput(
  input: CreateTransferInput,
  transfers: TransferSlip[],
  excludeTransferId?: number,
): string | null {
  if (input.fromWarehouseId === input.toWarehouseId) return 'Kho nguồn và kho đích phải khác nhau.'
  const warehouses = useWarehouseStore.getState().warehouses
  if (!warehouses.some((item) => item.id === input.fromWarehouseId && item.status === 'ACTIVE') ||
      !warehouses.some((item) => item.id === input.toWarehouseId && item.status === 'ACTIVE')) {
    return 'Vui lòng chọn hai kho đang hoạt động.'
  }
  if (isWarehouseLocked(input.fromWarehouseId) || isWarehouseLocked(input.toWarehouseId)) {
    return 'Kho đang khóa giao dịch để kiểm kê.'
  }
  if (!input.lines.length) return 'Phiếu chuyển phải có ít nhất một sản phẩm.'
  const productIds = new Set<number>()
  const serials = new Set<string>()
  for (const line of input.lines) {
    const product = products.find((item) => item.id === line.productId)
    if (!product) return `Không tìm thấy sản phẩm ${line.productId}.`
    if (productIds.has(line.productId)) return 'Mỗi sản phẩm chỉ được thêm một lần vào phiếu.'
    if (!Number.isInteger(line.qtySent) || line.qtySent < 1 || line.qtySent > 2_147_483_647) {
      return 'Số lượng chuyển phải là số nguyên dương hợp lệ.'
    }
    if (product.hasSerial && line.serialsSent.length !== line.qtySent) {
      return `${product.code}: số serial phải khớp với số lượng chuyển.`
    }
    if (!product.hasSerial && line.serialsSent.length > 0) {
      return `${product.code} không quản lý theo serial.`
    }
    for (const serial of line.serialsSent) {
      const key = serial.trim().toLocaleLowerCase()
      if (!key || serials.has(key)) return `Serial ${serial} bị trùng hoặc không hợp lệ trong phiếu.`
      serials.add(key)
    }
    const available = getTransferAvailable(line.productId, input.fromWarehouseId, transfers, excludeTransferId)
    if (line.qtySent > available) {
      return `${product.code}: tồn khả dụng tại kho nguồn chỉ còn ${available} ${product.unit}.`
    }
    productIds.add(line.productId)
  }
  return null
}

const initialTransfers: TransferSlip[] = [
  {
    id: 1,
    code: 'PCK-2026-0001',
    fromWarehouseId: 1,
    toWarehouseId: 2,
    status: 'PENDING',
    createdBy: 'Nguyễn Văn An',
    approvedBy: '',
    shippedBy: '',
    receivedBy: '',
    shippedAt: null,
    expectedDate: '2026-12-02',
    receivedAt: null,
    shippingMethod: 'CARRIER',
    trackingNo: '',
    shippingCost: 180_000,
    totalValue: 3_600_000,
    reason: 'Bổ sung hàng cho kho Hồ Chí Minh',
    rejectReason: '',
    note: '',
    createdAt: timestamp(27, 9),
    lines: [makeLine(0, 4, 101), makeLine(2, 2, 102, ['SN-KEY-021', 'SN-KEY-022'])],
    discrepancies: [],
  },
  {
    id: 2,
    code: 'PCK-2026-0002',
    fromWarehouseId: 2,
    toWarehouseId: 1,
    status: 'IN_TRANSIT',
    createdBy: 'Trần Thị Bình',
    approvedBy: 'Nguyễn Văn An',
    shippedBy: 'Trần Thị Bình',
    receivedBy: '',
    shippedAt: timestamp(28, 8),
    expectedDate: '2026-12-01',
    receivedAt: null,
    shippingMethod: 'CARRIER',
    trackingNo: 'GHN-TF-9021',
    shippingCost: 120_000,
    totalValue: 1_800_000,
    reason: 'Điều chuyển theo nhu cầu bán hàng',
    rejectReason: '',
    note: 'Liên hệ kho nhận trước khi giao.',
    createdAt: timestamp(26, 15),
    lines: [makeLine(1, 3, 201, ['SN-MOUSE-031', 'SN-MOUSE-032', 'SN-MOUSE-033'])],
    discrepancies: [],
  },
  {
    id: 3,
    code: 'PCK-2026-0003',
    fromWarehouseId: 1,
    toWarehouseId: 3,
    status: 'DISCREPANCY',
    createdBy: 'Lê Quốc Cường',
    approvedBy: 'Nguyễn Văn An',
    shippedBy: 'Lê Quốc Cường',
    receivedBy: 'Đỗ Thanh Mai',
    shippedAt: timestamp(24, 10),
    expectedDate: '2026-11-27',
    receivedAt: timestamp(27, 16),
    shippingMethod: 'INTERNAL',
    trackingNo: '',
    shippingCost: 0,
    totalValue: 2_100_000,
    reason: 'Cân bằng tồn kho',
    rejectReason: '',
    note: 'Thiếu một sản phẩm khi nhận.',
    createdAt: timestamp(22, 11),
    lines: [makeLine(0, 5, 301, [], 4)],
    discrepancies: [{
      id: '301-MISSING',
      lineId: 301,
      type: 'MISSING',
      qty: 1,
      serials: [],
      resolution: null,
    }],
  },
  {
    id: 4,
    code: 'PCK-2026-0004',
    fromWarehouseId: 3,
    toWarehouseId: 2,
    status: 'COMPLETED',
    createdBy: 'Đỗ Thanh Mai',
    approvedBy: 'Nguyễn Văn An',
    shippedBy: 'Đỗ Thanh Mai',
    receivedBy: 'Trần Thị Bình',
    shippedAt: timestamp(20, 9),
    expectedDate: '2026-11-22',
    receivedAt: timestamp(22, 14),
    shippingMethod: 'INTERNAL',
    trackingNo: '',
    shippingCost: 0,
    totalValue: 525_000,
    reason: 'Điều chuyển nội bộ',
    rejectReason: '',
    note: '',
    createdAt: timestamp(19, 13),
    lines: [makeLine(2, 1, 401, ['SN-KEY-020'], 1)],
    discrepancies: [],
  },
  {
    id: 5,
    code: 'PCK-2026-0005',
    fromWarehouseId: 2,
    toWarehouseId: 3,
    status: 'DRAFT',
    createdBy: 'Nguyễn Văn An',
    approvedBy: '',
    shippedBy: '',
    receivedBy: '',
    shippedAt: null,
    expectedDate: '2026-12-05',
    receivedAt: null,
    shippingMethod: 'INTERNAL',
    trackingNo: '',
    shippingCost: 0,
    totalValue: 720_000,
    reason: 'Điều chuyển thiết bị giữa các kho',
    rejectReason: '',
    note: '',
    createdAt: timestamp(29, 10),
    lines: [makeLine(3, 2, 501)],
    discrepancies: [],
  },
]

function findProduct(productId: number) {
  return products.find((product) => product.id === productId)
}

function validReceiveLines(transfer: TransferSlip, received: ReceiveTransferLineInput[]) {
  if (received.length !== transfer.lines.length) return false
  return transfer.lines.every((line) => {
    const result = received.find((item) => item.lineId === line.id)
    if (!result || !Number.isInteger(result.qtyReceived) || result.qtyReceived < 0) return false
    const damagedSerials = result.serialsDamaged ?? []
    if (line.hasSerial) {
      const receivedSerials = result.serialsReceived.map((serial) => serial.trim().toLocaleLowerCase())
      const damagedKeys = damagedSerials.map((serial) => serial.trim().toLocaleLowerCase())
      return result.serialsReceived.length === result.qtyReceived &&
        receivedSerials.every(Boolean) &&
        new Set(receivedSerials).size === receivedSerials.length &&
        new Set(damagedKeys).size === damagedKeys.length &&
        damagedKeys.every((serial) => receivedSerials.includes(serial)) &&
        (result.qtyDamaged === undefined || result.qtyDamaged === damagedSerials.length)
    }
    return result.serialsReceived.length === 0 &&
      damagedSerials.length === 0 &&
      Number.isInteger(result.qtyDamaged ?? 0) &&
      (result.qtyDamaged ?? 0) >= 0 &&
      (result.qtyDamaged ?? 0) <= result.qtyReceived
  })
}

function discrepanciesForLine(line: TransferLine, received: ReceiveTransferLineInput): TransferDiscrepancy[] {
  const discrepancies: TransferDiscrepancy[] = []
  if (line.hasSerial) {
    const receivedKeys = new Set(received.serialsReceived.map((serial) => serial.trim().toLocaleLowerCase()))
    const sentKeys = new Set(line.serialsSent.map((serial) => serial.trim().toLocaleLowerCase()))
    const missing = line.serialsSent.filter((serial) => !receivedKeys.has(serial.trim().toLocaleLowerCase()))
    const excess = received.serialsReceived.filter((serial) => !sentKeys.has(serial.trim().toLocaleLowerCase()))
    const damaged = received.serialsDamaged ?? []
    if (missing.length) discrepancies.push({ id: `${line.id}-MISSING`, lineId: line.id, type: 'MISSING', qty: missing.length, serials: missing, resolution: null })
    if (damaged.length) discrepancies.push({ id: `${line.id}-DAMAGED`, lineId: line.id, type: 'DAMAGED', qty: damaged.length, serials: damaged, resolution: null })
    if (excess.length) discrepancies.push({ id: `${line.id}-EXCESS`, lineId: line.id, type: 'EXCESS', qty: excess.length, serials: excess, resolution: null })
    return discrepancies
  }

  const missing = Math.max(0, line.qtySent - received.qtyReceived)
  const excess = Math.max(0, received.qtyReceived - line.qtySent)
  const damaged = received.qtyDamaged ?? 0
  if (missing) discrepancies.push({ id: `${line.id}-MISSING`, lineId: line.id, type: 'MISSING', qty: missing, serials: [], resolution: null })
  if (damaged) discrepancies.push({ id: `${line.id}-DAMAGED`, lineId: line.id, type: 'DAMAGED', qty: damaged, serials: [], resolution: null })
  if (excess) discrepancies.push({ id: `${line.id}-EXCESS`, lineId: line.id, type: 'EXCESS', qty: excess, serials: [], resolution: null })
  return discrepancies
}

function makeTransferLines(id: number, input: TransferLineInput[]) {
  return input.map((item, index): TransferLine => {
    const product = findProduct(item.productId)
    if (!product) throw new Error(`Unknown transfer product id: ${item.productId}`)
    return {
      id: id * 100 + index + 1,
      productId: product.id,
      productCode: product.code,
      productName: product.name,
      unit: product.unit,
      hasSerial: product.hasSerial,
      qtySent: item.qtySent,
      qtyReceived: null,
      serialsSent: item.serialsSent.map((serial) => serial.trim()),
      serialsReceived: [],
      conditionNote: '',
    }
  })
}

function totalValue(lines: TransferLine[]) {
  return lines.reduce((sum, line) => sum + line.qtySent * (findProduct(line.productId)?.defaultPrice ?? 0), 0)
}

function statusAfterSubmission(value: number): 'APPROVED' | 'PENDING' {
  return transferApprovalThreshold <= 0 || value < transferApprovalThreshold ? 'APPROVED' : 'PENDING'
}

type TransferStore = {
  transfers: TransferSlip[]
  create: (input: CreateTransferInput) => { record: TransferSlip | null; error: string | null }
  update: (id: number, input: CreateTransferInput) => string | null
  submit: (id: number) => string | null
  approve: (id: number) => string | null
  reject: (id: number, reason: string) => string | null
  ship: (id: number, trackingNo: string) => string | null
  receive: (id: number, lines: ReceiveTransferLineInput[]) => string | null
  resolveDiscrepancy: (id: number, discrepancyId: string, resolution: TransferDiscrepancyResolution) => string | null
  completeReceived: (id: number) => string | null
  completeDiscrepancy: (id: number) => string | null
  cancel: (id: number) => string | null
}

export const useTransferStore = create<TransferStore>((set, get) => ({
  transfers: initialTransfers,
  create: (input) => {
    const validationError = validateTransferInput(input, get().transfers)
    if (validationError) return { record: null, error: validationError }
    const id = Math.max(0, ...get().transfers.map((transfer) => transfer.id)) + 1
    const lines = makeTransferLines(id, input.lines)
    const total = totalValue(lines)
    const status = input.submitForApproval ? statusAfterSubmission(total) : 'DRAFT'
    const transfer: TransferSlip = {
      id,
      code: `PCK-${new Date().getFullYear()}-${String(id).padStart(4, '0')}`,
      fromWarehouseId: input.fromWarehouseId,
      toWarehouseId: input.toWarehouseId,
      status,
      createdBy: mockSessionUser.fullName,
      approvedBy: status === 'APPROVED' ? mockSessionUser.fullName : '',
      shippedBy: '',
      receivedBy: '',
      shippedAt: null,
      expectedDate: input.expectedDate,
      receivedAt: null,
      shippingMethod: input.shippingMethod,
      trackingNo: input.trackingNo.trim(),
      shippingCost: input.shippingCost,
      totalValue: total,
      reason: input.reason.trim(),
      rejectReason: '',
      note: input.note.trim(),
      createdAt: new Date().toISOString(),
      lines,
      discrepancies: [],
    }
    set((state) => ({ transfers: [transfer, ...state.transfers] }))
    return { record: transfer, error: null }
  },
  update: (id, input) => {
    const current = get().transfers.find((transfer) => transfer.id === id)
    if (!current || current.status !== 'DRAFT') return 'Chỉ có thể sửa phiếu nháp.'
    const validationError = validateTransferInput(input, get().transfers, id)
    if (validationError) return validationError
    const lines = makeTransferLines(id, input.lines)
    set((state) => ({
      transfers: state.transfers.map((transfer) => transfer.id === id
        ? {
            ...transfer,
            fromWarehouseId: input.fromWarehouseId,
            toWarehouseId: input.toWarehouseId,
            expectedDate: input.expectedDate,
            shippingMethod: input.shippingMethod,
            trackingNo: input.trackingNo.trim(),
            shippingCost: input.shippingCost,
            totalValue: totalValue(lines),
            reason: input.reason.trim(),
            note: input.note.trim(),
            lines,
          }
        : transfer),
    }))
    return null
  },
  submit: (id) => {
    const transfer = get().transfers.find((item) => item.id === id)
    if (!transfer || transfer.status !== 'DRAFT') return 'Chỉ có thể gửi duyệt phiếu nháp.'
    const validationError = validateTransferInput({
      fromWarehouseId: transfer.fromWarehouseId,
      toWarehouseId: transfer.toWarehouseId,
      expectedDate: transfer.expectedDate,
      shippingMethod: transfer.shippingMethod,
      trackingNo: transfer.trackingNo,
      shippingCost: transfer.shippingCost,
      reason: transfer.reason,
      note: transfer.note,
      lines: transfer.lines.map(({ productId, qtySent, serialsSent }) => ({ productId, qtySent, serialsSent })),
      submitForApproval: true,
    }, get().transfers, id)
    if (validationError) return validationError
    const status = statusAfterSubmission(transfer.totalValue)
    set((state) => ({
      transfers: state.transfers.map((item) => item.id === id
        ? { ...item, status, approvedBy: status === 'APPROVED' ? mockSessionUser.fullName : '' }
        : item),
    }))
    return null
  },
  approve: (id) => {
    const transfer = get().transfers.find((item) => item.id === id)
    if (!isManager()) return 'Chỉ quản lý mới được duyệt phiếu chuyển.'
    if (!transfer || transfer.status !== 'PENDING') return 'Chỉ có thể duyệt phiếu đang chờ duyệt.'
    if (isWarehouseLocked(transfer.fromWarehouseId) || isWarehouseLocked(transfer.toWarehouseId)) {
      return 'Kho đang khóa giao dịch để kiểm kê.'
    }
    if (transfer.lines.some((line) =>
      line.qtySent > getTransferAvailable(line.productId, transfer.fromWarehouseId, get().transfers, id),
    )) {
      return 'Kho nguồn không còn đủ tồn khả dụng.'
    }
    set((state) => ({
      transfers: state.transfers.map((item) => item.id === id
        ? { ...item, status: 'APPROVED', approvedBy: mockSessionUser.fullName }
        : item),
    }))
    return null
  },
  reject: (id, reason) => {
    const transfer = get().transfers.find((item) => item.id === id)
    if (!isManager()) return 'Chỉ quản lý mới được từ chối phiếu chuyển.'
    if (!transfer || transfer.status !== 'PENDING') return 'Chỉ có thể từ chối phiếu đang chờ duyệt.'
    if (!reason.trim()) return 'Vui lòng nhập lý do từ chối.'
    set((state) => ({
      transfers: state.transfers.map((item) => item.id === id
        ? { ...item, status: 'DRAFT', rejectReason: reason.trim() }
        : item),
    }))
    return null
  },
  ship: (id, trackingNo) => {
    const transfer = get().transfers.find((item) => item.id === id)
    if (!transfer || transfer.status !== 'APPROVED') return 'Chỉ có thể xuất chuyển phiếu đã duyệt.'
    if (isWarehouseLocked(transfer.fromWarehouseId) || isWarehouseLocked(transfer.toWarehouseId)) {
      return 'Kho đang khóa giao dịch để kiểm kê.'
    }
    set((state) => ({
      transfers: state.transfers.map((item) => item.id === id
        ? {
            ...item,
            status: 'IN_TRANSIT',
            trackingNo: trackingNo.trim() || item.trackingNo,
            shippedBy: mockSessionUser.fullName,
            shippedAt: new Date().toISOString(),
          }
        : item),
    }))
    return null
  },
  receive: (id, lines) => {
    const transfer = get().transfers.find((item) => item.id === id)
    if (!transfer || transfer.status !== 'IN_TRANSIT') return 'Chỉ có thể nhận phiếu đang vận chuyển.'
    if (isWarehouseLocked(transfer.toWarehouseId)) return 'Kho đang khóa giao dịch để kiểm kê.'
    if (!validReceiveLines(transfer, lines)) return 'Số lượng nhận, serial hoặc số hàng hỏng không hợp lệ.'
    const discrepancies = transfer.lines.flatMap((line) => {
      const receivedLine = lines.find((item) => item.lineId === line.id)
      return receivedLine ? discrepanciesForLine(line, receivedLine) : []
    })
    set((state) => ({
      transfers: state.transfers.map((item) => item.id === id
        ? {
            ...item,
            status: discrepancies.length ? 'DISCREPANCY' : 'RECEIVED',
            receivedBy: mockSessionUser.fullName,
            receivedAt: new Date().toISOString(),
            lines: item.lines.map((line) => {
              const receivedLine = lines.find((result) => result.lineId === line.id)
              return receivedLine
                ? { ...line, qtyReceived: receivedLine.qtyReceived, serialsReceived: receivedLine.serialsReceived }
                : line
            }),
            discrepancies,
          }
        : item),
    }))
    return null
  },
  resolveDiscrepancy: (id, discrepancyId, resolution) => {
    const transfer = get().transfers.find((item) => item.id === id)
    if (!isManager()) return 'Chỉ quản lý mới được xử lý sai lệch chuyển kho.'
    if (!transfer || transfer.status !== 'DISCREPANCY') return 'Phiếu không có sai lệch cần xử lý.'
    if (!transfer.discrepancies.some((item) => item.id === discrepancyId)) return 'Không tìm thấy sai lệch cần xử lý.'
    set((state) => ({
      transfers: state.transfers.map((item) => item.id === id
        ? {
            ...item,
            discrepancies: item.discrepancies.map((discrepancy) => discrepancy.id === discrepancyId
              ? { ...discrepancy, resolution }
              : discrepancy),
          }
        : item),
    }))
    return null
  },
  completeReceived: (id) => {
    const transfer = get().transfers.find((item) => item.id === id)
    if (!transfer || transfer.status !== 'RECEIVED') return 'Chỉ có thể hoàn tất phiếu đã nhận đủ hàng.'
    set((state) => ({
      transfers: state.transfers.map((item) => item.id === id ? { ...item, status: 'COMPLETED' } : item),
    }))
    return null
  },
  completeDiscrepancy: (id) => {
    const transfer = get().transfers.find((item) => item.id === id)
    if (!transfer || transfer.status !== 'DISCREPANCY') return 'Phiếu không có sai lệch cần xử lý.'
    if (transfer.discrepancies.some((item) => !item.resolution)) return 'Cần xử lý từng dòng sai lệch trước khi hoàn tất.'
    set((state) => ({
      transfers: state.transfers.map((item) => item.id === id ? { ...item, status: 'COMPLETED' } : item),
    }))
    return null
  },
  cancel: (id) => {
    const transfer = get().transfers.find((item) => item.id === id)
    if (!transfer || !['DRAFT', 'PENDING', 'APPROVED'].includes(transfer.status)) {
      return 'Chỉ có thể hủy phiếu nháp, đang chờ duyệt hoặc đã duyệt.'
    }
    if (isWarehouseLocked(transfer.fromWarehouseId) || isWarehouseLocked(transfer.toWarehouseId)) {
      return 'Kho đang khóa giao dịch để kiểm kê.'
    }
    set((state) => ({
      transfers: state.transfers.map((item) => item.id === id ? { ...item, status: 'CANCELLED' } : item),
    }))
    return null
  },
}))

export const transferWarehouses = warehouseSeed

export function transferStatusLabel(status: TransferStatus) {
  return {
    DRAFT: 'Nháp',
    PENDING: 'Chờ duyệt',
    APPROVED: 'Đã duyệt',
    IN_TRANSIT: 'Đang vận chuyển',
    RECEIVED: 'Đã nhận',
    DISCREPANCY: 'Có sai lệch',
    COMPLETED: 'Hoàn tất',
    CANCELLED: 'Đã hủy',
  }[status]
}

export function transferProducts(warehouseId: number) {
  return products.map((product) => ({
    id: product.id,
    code: product.code,
    name: product.name,
    unit: product.unit,
    hasSerial: product.hasSerial,
    available: getTransferAvailable(product.id, warehouseId, useTransferStore.getState().transfers),
    defaultPrice: product.defaultPrice,
  }))
}

export function transferWarehouse(warehouseId: number) {
  return useWarehouseStore.getState().warehouses.find((warehouse) => warehouse.id === warehouseId)
}
