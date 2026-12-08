import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { useExportStore, getExportAvailable, exportProducts } from '../exports/exportStore'
import { useHoldStore } from '../holds/holdStore'
import { useReceiptStore } from '../receipts/receiptStore'
import { useStocktakeStore } from '../stocktakes/stocktakeStore'
import { useTransferStore } from '../transfers/transferStore'
import { useMockInventoryStore } from './mockInventory'

describe('warehouse transaction controls', () => {
  let initialExports: ReturnType<typeof useExportStore.getState>['slips']
  let initialReceipts: ReturnType<typeof useReceiptStore.getState>['receipts']
  let initialStocktakes: ReturnType<typeof useStocktakeStore.getState>['stocktakes']
  let initialHolds: ReturnType<typeof useHoldStore.getState>['holds']
  let initialTransfers: ReturnType<typeof useTransferStore.getState>['transfers']

  beforeEach(() => {
    initialExports = useExportStore.getState().slips
    initialReceipts = useReceiptStore.getState().receipts
    initialStocktakes = useStocktakeStore.getState().stocktakes
    initialHolds = useHoldStore.getState().holds
    initialTransfers = useTransferStore.getState().transfers
    useStocktakeStore.setState({ stocktakes: [] })
    useHoldStore.setState({ holds: [] })
    useTransferStore.setState({ transfers: [] })
    useMockInventoryStore.getState().resetMovements()
  })

  afterEach(() => {
    useExportStore.setState({ slips: initialExports })
    useReceiptStore.setState({ receipts: initialReceipts })
    useStocktakeStore.setState({ stocktakes: initialStocktakes })
    useHoldStore.setState({ holds: initialHolds })
    useTransferStore.setState({ transfers: initialTransfers })
    useMockInventoryStore.getState().resetMovements()
  })

  it('blocks receipt and export creation and confirmation while a warehouse is locked', () => {
    const stocktake = useStocktakeStore.getState().create({
      warehouseId: 1,
      productIds: [1],
      lockTransactions: true,
      note: '',
    })
    expect(stocktake.record).not.toBeNull()

    const sampleExport = initialExports[0]
    const {
      id: _exportId,
      code: _exportCode,
      status: _exportStatus,
      stockReserved: _stockReserved,
      subtotal: _exportSubtotal,
      vatAmount: _exportVat,
      totalAmount: _exportTotal,
      paidAmount: _exportPaid,
      paymentStatus: _exportPaymentStatus,
      createdBy: _exportCreatedBy,
      confirmedBy: _confirmedBy,
      exportedBy: _exportedBy,
      createdAt: _exportCreatedAt,
      confirmedAt: _confirmedAt,
      exportedAt: _exportedAt,
      cancelledAt: _cancelledAt,
      ...exportInput
    } = sampleExport

    const sampleReceipt = initialReceipts[0]
    const {
      id: _receiptId,
      code: _receiptCode,
      status: _receiptStatus,
      subtotal: _receiptSubtotal,
      vatAmount: _receiptVat,
      totalAmount: _receiptTotal,
      paidAmount: _receiptPaid,
      paymentStatus: _receiptPaymentStatus,
      createdAt: _receiptCreatedAt,
      confirmedAt: _receiptConfirmedAt,
      cancelledAt: _receiptCancelledAt,
      ...receiptInput
    } = sampleReceipt

    expect(useExportStore.getState().create({ ...exportInput, warehouseId: 1 })).toMatchObject({
      record: null,
      error: 'Kho đang khóa giao dịch để kiểm kê.',
    })
    expect(useReceiptStore.getState().create({ ...receiptInput, warehouseId: 1 })).toMatchObject({
      record: null,
      error: 'Kho đang khóa giao dịch để kiểm kê.',
    })
    expect(useExportStore.getState().setStatus(1, 'CONFIRMED')).toContain('đang khóa')
    expect(useReceiptStore.getState().setStatus(1, 'CONFIRMED')).toContain('đang khóa')
  })

  it('subtracts active export reservations from availability and excludes the edited slip', () => {
    useExportStore.setState({ slips: [] })
    const product = exportProducts.find((item) => getExportAvailable(item.id, 1) > 0)
    if (!product) throw new Error('A product with available stock is required.')
    const available = getExportAvailable(product.id, 1)
    const sample = initialExports[0]
    const reservation = {
      ...sample,
      id: 99,
      warehouseId: 1,
      status: 'CONFIRMED' as const,
      stockReserved: true,
      lines: [{ ...sample.lines[0], productId: product.id, qty: available }],
    }
    useExportStore.setState({ slips: [reservation] })

    expect(getExportAvailable(product.id, 1)).toBe(0)
    expect(getExportAvailable(product.id, 1, reservation.id)).toBe(available)
  })
})
