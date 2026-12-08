import { stockAt } from './mockInventory'

type ExportReservation = {
  id: number
  warehouseId: number
  stockReserved: boolean
  status: string
  lines: { productId: number; qty: number }[]
}

type HoldReservation = {
  id: number
  productId: number
  warehouseId: number
  qty: number
  refType: string
  refId: number | null
  status: string
}

type TransferReservation = {
  id: number
  fromWarehouseId: number
  status: string
  lines: { productId: number; qtySent: number }[]
}

type StockAvailabilitySources = {
  exports: () => ExportReservation[]
  holds: () => HoldReservation[]
  transfers: () => TransferReservation[]
}

export type StockAvailabilityExclusions = {
  exportId?: number
  holdId?: number
  transferId?: number
  exports?: ExportReservation[]
  holds?: HoldReservation[]
  transfers?: TransferReservation[]
}

let sources: StockAvailabilitySources = {
  exports: () => [],
  holds: () => [],
  transfers: () => [],
}

export function registerStockAvailabilitySources(next: Partial<StockAvailabilitySources>) {
  sources = { ...sources, ...next }
}

export function getAvailableStock(
  productId: number,
  warehouseId: number,
  exclusions: StockAvailabilityExclusions = {},
) {
  const exports = exclusions.exports ?? sources.exports()
  const holds = exclusions.holds ?? sources.holds()
  const transfers = exclusions.transfers ?? sources.transfers()
  const exportReservations = exports
    .filter((slip) =>
      slip.id !== exclusions.exportId &&
      slip.warehouseId === warehouseId &&
      slip.stockReserved &&
      ['PENDING', 'CONFIRMED'].includes(slip.status),
    )
    .reduce((total, slip) => total + slip.lines
      .filter((line) => line.productId === productId)
      .reduce((quantity, line) => quantity + line.qty, 0), 0)

  const heldQuantity = holds
    .filter((hold) =>
      hold.id !== exclusions.holdId &&
      hold.productId === productId &&
      hold.warehouseId === warehouseId &&
      hold.status === 'ACTIVE' &&
      (
        ['MANUAL', 'RENTAL'].includes(hold.refType) ||
        (hold.refType === 'EXPORT_SLIP' && !exports.some((slip) =>
          slip.id === hold.refId &&
          slip.stockReserved &&
          ['PENDING', 'CONFIRMED'].includes(slip.status),
        )) ||
        (hold.refType === 'TRANSFER' && !transfers.some((transfer) =>
          transfer.id === hold.refId &&
          ['PENDING', 'APPROVED', 'IN_TRANSIT', 'RECEIVED', 'DISCREPANCY'].includes(transfer.status),
        ))
      ),
    )
    .reduce((total, hold) => total + hold.qty, 0)

  const transferReservations = transfers
    .filter((transfer) =>
      transfer.id !== exclusions.transferId &&
      transfer.fromWarehouseId === warehouseId &&
      ['PENDING', 'APPROVED', 'IN_TRANSIT', 'RECEIVED', 'DISCREPANCY'].includes(transfer.status),
    )
    .reduce((total, transfer) => total + transfer.lines
      .filter((line) => line.productId === productId)
      .reduce((quantity, line) => quantity + line.qtySent, 0), 0)

  return Math.max(0, stockAt(productId, warehouseId) - exportReservations - heldQuantity - transferReservations)
}
