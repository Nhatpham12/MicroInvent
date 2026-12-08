import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { useExportStore, getExportAvailable, exportProducts } from '../exports/exportStore'
import { useReceiptStore } from '../receipts/receiptStore'
import { useStocktakeStore } from '../stocktakes/stocktakeStore'

describe('warehouse transaction controls', () => {
  let initialExports: ReturnType<typeof useExportStore.getState>['slips']
  let initialReceipts: ReturnType<typeof useReceiptStore.getState>['receipts']
  let initialStocktakes: ReturnType<typeof useStocktakeStore.getState>['stocktakes']

  beforeEach(() => {
    initialExports = useExportStore.getState().slips
    initialReceipts = useReceiptStore.getState().receipts
    initialStocktakes = useStocktakeStore.getState().stocktakes
    useStocktakeStore.setState({ stocktakes: [] })
  })

  afterEach(() => {
    useExportStore.setState({ slips: initialExports })
    useReceiptStore.setState({ receipts: initialReceipts })
    useStocktakeStore.setState({ stocktakes: initialStocktakes })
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
    const product = exportProducts.find((item) => item.availableByWarehouse[1] > 0)
    if (!product) throw new Error('A product with available stock is required.')
    const available = product.availableByWarehouse[1]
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

  it('blocks cancelling a confirmed export while its warehouse is locked', () => {
    const stocktake = useStocktakeStore.getState().create({
      warehouseId: 2,
      productIds: [1],
      lockTransactions: true,
      note: '',
    })
    expect(stocktake.record).not.toBeNull()
    useExportStore.setState((state) => ({
      slips: state.slips.map((slip) => slip.id === 4
        ? { ...slip, status: 'CONFIRMED', stockReserved: true, paidAmount: 0 }
        : slip),
    }))

    expect(useExportStore.getState().setStatus(4, 'CANCELLED')).toContain('đang khóa')
    expect(useExportStore.getState().slips.find((slip) => slip.id === 4)?.status).toBe('CONFIRMED')
  })
})
