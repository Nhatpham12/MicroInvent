import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { useStocktakeStore } from '../stocktakes/stocktakeStore'
import { useReceiptStore } from './receiptStore'

describe('receipt cancellations', () => {
  let initialReceipts: ReturnType<typeof useReceiptStore.getState>['receipts']
  let initialStocktakes: ReturnType<typeof useStocktakeStore.getState>['stocktakes']

  beforeEach(() => {
    initialReceipts = useReceiptStore.getState().receipts
    initialStocktakes = useStocktakeStore.getState().stocktakes
    useStocktakeStore.setState({ stocktakes: [] })
  })

  afterEach(() => {
    useReceiptStore.setState({ receipts: initialReceipts })
    useStocktakeStore.setState({ stocktakes: initialStocktakes })
  })

  it('blocks cancelling a confirmed receipt while its warehouse is locked', () => {
    useReceiptStore.setState((state) => ({
      receipts: state.receipts.map((receipt) => receipt.id === 2 ? { ...receipt, paidAmount: 0 } : receipt),
    }))
    const stocktake = useStocktakeStore.getState().create({
      warehouseId: 2,
      productIds: [],
      lockTransactions: true,
      note: '',
    })
    expect(stocktake.record).not.toBeNull()

    expect(useReceiptStore.getState().setStatus(2, 'CANCELLED')).toContain('khóa giao dịch')
    expect(useReceiptStore.getState().receipts.find((receipt) => receipt.id === 2)?.status).toBe('CONFIRMED')
  })

  it('returns an error instead of reporting success when cancelling a paid receipt', () => {
    expect(useReceiptStore.getState().setStatus(2, 'CANCELLED')).toContain('đã có thanh toán')
    expect(useReceiptStore.getState().receipts.find((receipt) => receipt.id === 2)?.status).toBe('CONFIRMED')
  })
})
