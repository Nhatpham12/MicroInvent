import { create } from 'zustand'
import { mockSessionUser } from '../auth/mockSession'
import { exportProducts } from '../exports/exportStore'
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
}

const products = exportProducts
const timestamp = (day: number, hour: number) =>
  `2026-11-${String(day).padStart(2, '0')}T${String(hour).padStart(2, '0')}:15:00`

function makeLine(productIndex: number, qtySent: number, serialsSent: string[] = [], qtyReceived: number | null = null): TransferLine {
  const product = products[productIndex]
  return {
    id: product.id,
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
    lines: [makeLine(0, 4), makeLine(2, 2, ['SN-KEY-021', 'SN-KEY-022'])],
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
    lines: [makeLine(1, 3, ['SN-MOUSE-031', 'SN-MOUSE-032', 'SN-MOUSE-033'])],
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
    lines: [makeLine(0, 5, [], 4)],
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
    lines: [makeLine(2, 1, ['SN-KEY-020'], 1)],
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
    lines: [makeLine(3, 2)],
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
    return !line.hasSerial || result.serialsReceived.length === result.qtyReceived
  })
}

type TransferStore = {
  transfers: TransferSlip[]
  create: (input: CreateTransferInput) => TransferSlip
  submit: (id: number) => string | null
  approve: (id: number) => string | null
  ship: (id: number, trackingNo: string) => string | null
  receive: (id: number, lines: ReceiveTransferLineInput[]) => string | null
  completeReceived: (id: number) => string | null
  completeDiscrepancy: (id: number, note: string) => string | null
  cancel: (id: number) => string | null
}

export const useTransferStore = create<TransferStore>((set, get) => ({
  transfers: initialTransfers,
  create: (input) => {
    const id = Math.max(0, ...get().transfers.map((transfer) => transfer.id)) + 1
    const lines = input.lines.map((item, index): TransferLine => {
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
        serialsSent: item.serialsSent,
        serialsReceived: [],
        conditionNote: '',
      }
    })
    const transfer: TransferSlip = {
      id,
      code: `PCK-${new Date().getFullYear()}-${String(id).padStart(4, '0')}`,
      fromWarehouseId: input.fromWarehouseId,
      toWarehouseId: input.toWarehouseId,
      status: input.submitForApproval ? 'PENDING' : 'DRAFT',
      createdBy: mockSessionUser.fullName,
      approvedBy: '',
      shippedBy: '',
      receivedBy: '',
      shippedAt: null,
      expectedDate: input.expectedDate,
      receivedAt: null,
      shippingMethod: input.shippingMethod,
      trackingNo: input.trackingNo.trim(),
      shippingCost: input.shippingCost,
      totalValue: lines.reduce((sum, line) => {
        const price = findProduct(line.productId)?.defaultPrice ?? 0
        return sum + line.qtySent * price
      }, 0),
      reason: input.reason.trim(),
      rejectReason: '',
      note: input.note.trim(),
      createdAt: new Date().toISOString(),
      lines,
    }
    set((state) => ({ transfers: [transfer, ...state.transfers] }))
    return transfer
  },
  submit: (id) => {
    const transfer = get().transfers.find((item) => item.id === id)
    if (!transfer || transfer.status !== 'DRAFT') return 'Chỉ có thể gửi duyệt phiếu nháp.'
    set((state) => ({
      transfers: state.transfers.map((item) => item.id === id ? { ...item, status: 'PENDING' } : item),
    }))
    return null
  },
  approve: (id) => {
    const transfer = get().transfers.find((item) => item.id === id)
    if (!transfer || transfer.status !== 'PENDING') return 'Chỉ có thể duyệt phiếu đang chờ duyệt.'
    set((state) => ({
      transfers: state.transfers.map((item) => item.id === id
        ? { ...item, status: 'APPROVED', approvedBy: mockSessionUser.fullName }
        : item),
    }))
    return null
  },
  ship: (id, trackingNo) => {
    const transfer = get().transfers.find((item) => item.id === id)
    if (!transfer || transfer.status !== 'APPROVED') return 'Chỉ có thể xuất chuyển phiếu đã duyệt.'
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
    if (!validReceiveLines(transfer, lines)) return 'Số lượng nhận hoặc danh sách serial không hợp lệ.'
    const discrepancy = transfer.lines.some((line) => {
      const receivedLine = lines.find((item) => item.lineId === line.id)
      return receivedLine?.qtyReceived !== line.qtySent ||
        (line.hasSerial && [...receivedLine.serialsReceived].sort().join('|') !== [...line.serialsSent].sort().join('|'))
    })
    set((state) => ({
      transfers: state.transfers.map((item) => item.id === id
        ? {
            ...item,
            status: discrepancy ? 'DISCREPANCY' : 'RECEIVED',
            receivedBy: mockSessionUser.fullName,
            receivedAt: new Date().toISOString(),
            lines: item.lines.map((line) => {
              const receivedLine = lines.find((result) => result.lineId === line.id)
              return receivedLine
                ? { ...line, qtyReceived: receivedLine.qtyReceived, serialsReceived: receivedLine.serialsReceived }
                : line
            }),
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
  completeDiscrepancy: (id, note) => {
    const transfer = get().transfers.find((item) => item.id === id)
    if (!transfer || transfer.status !== 'DISCREPANCY') return 'Phiếu không có sai lệch cần xử lý.'
    set((state) => ({
      transfers: state.transfers.map((item) => item.id === id
        ? { ...item, status: 'COMPLETED', note: [item.note, note.trim()].filter(Boolean).join('\n') }
        : item),
    }))
    return null
  },
  cancel: (id) => {
    const transfer = get().transfers.find((item) => item.id === id)
    if (!transfer || !['DRAFT', 'PENDING'].includes(transfer.status)) {
      return 'Chỉ có thể hủy phiếu nháp hoặc phiếu đang chờ duyệt.'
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
    available: product.availableByWarehouse[warehouseId] ?? 0,
    defaultPrice: product.defaultPrice,
  }))
}

export function transferWarehouse(warehouseId: number) {
  return useWarehouseStore.getState().warehouses.find((warehouse) => warehouse.id === warehouseId)
}
