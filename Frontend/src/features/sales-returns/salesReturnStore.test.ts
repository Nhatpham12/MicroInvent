import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { useStocktakeStore } from '../stocktakes/stocktakeStore'
import { salesReturnRemainingQty, useSalesReturnStore } from './salesReturnStore'

function createReturn(qty: number, exportSlipId = 4, refundAmount = 0) {
  return useSalesReturnStore.getState().create({
    exportSlipId,
    returnWarehouseId: 2,
    returnType: 'RETURN',
    daysSinceDelivery: 4,
    feeRate: 0,
    feeAmount: 0,
    refundAmount,
    newExportSlipId: null,
    reason: 'Khách yêu cầu trả hàng.',
    lines: [{
      exportLineIndex: 0,
      productId: 1,
      productCode: 'SP-0001',
      productName: 'Cáp HDMI 2m',
      unit: 'Bộ',
      hasSerial: false,
      qty,
      serials: [],
      condition: 'GOOD',
    }],
  })
}

describe('sales returns', () => {
  let initialStocktakes: ReturnType<typeof useStocktakeStore.getState>['stocktakes']

  beforeEach(() => {
    initialStocktakes = useStocktakeStore.getState().stocktakes
    useSalesReturnStore.setState({ returns: [] })
    useStocktakeStore.setState({ stocktakes: [] })
  })

  afterEach(() => {
    useSalesReturnStore.setState({ returns: [] })
    useStocktakeStore.setState({ stocktakes: initialStocktakes })
  })

  it('reduces returnable quantity only after completing a draft', () => {
    const result = createReturn(2)
    expect(result.error).toBeNull()
    expect(result.record).not.toBeNull()
    if (!result.record) throw new Error('A return draft should be created.')

    expect(salesReturnRemainingQty(useSalesReturnStore.getState().returns, 4, 0, 3)).toBe(3)
    expect(useSalesReturnStore.getState().complete(result.record.id)).toBeNull()
    expect(salesReturnRemainingQty(useSalesReturnStore.getState().returns, 4, 0, 3)).toBe(1)
  })

  it('rejects a second completion that would return more than the source slip quantity', () => {
    const first = createReturn(2)
    const second = createReturn(2)
    expect(first.record).not.toBeNull()
    expect(second.record).not.toBeNull()
    if (!first.record || !second.record) throw new Error('Return drafts should be created.')

    expect(useSalesReturnStore.getState().complete(first.record.id)).toBeNull()
    expect(useSalesReturnStore.getState().complete(second.record.id)).toContain('vượt quá')
    expect(useSalesReturnStore.getState().returns.find((item) => item.id === second.record?.id)?.status).toBe('DRAFT')
  })

  it('does not allow returns from an export slip that has not been delivered', () => {
    const result = createReturn(1, 1)

    expect(result.record).toBeNull()
    expect(result.error).toContain('đã giao hàng')
  })

  it('rejects manually entered refunds until the return policy is confirmed', () => {
    const result = createReturn(1, 4, 100_000)

    expect(result.record).toBeNull()
    expect(result.error).toContain('chính sách đổi/trả')
  })

  it('rejects fractional return quantities instead of silently accepting them', () => {
    const result = createReturn(1.5)

    expect(result.record).toBeNull()
    expect(result.error).toContain('Số lượng trả')
  })

  it('blocks completing a return into a warehouse locked for stocktaking', () => {
    const result = createReturn(1)
    expect(result.record).not.toBeNull()
    if (!result.record) throw new Error('A return draft should be created.')

    const stocktake = useStocktakeStore.getState().create({
      warehouseId: result.record.returnWarehouseId,
      productIds: [],
      lockTransactions: true,
      note: '',
    })
    expect(stocktake.record).not.toBeNull()

    expect(useSalesReturnStore.getState().complete(result.record.id)).toContain('khóa giao dịch')
    expect(useSalesReturnStore.getState().returns[0].status).toBe('DRAFT')
  })

  it('rejects an exchange without a linked replacement export slip', () => {
    const result = useSalesReturnStore.getState().create({
      exportSlipId: 4,
      returnWarehouseId: 2,
      returnType: 'EXCHANGE_HIGHER_EQUAL',
      daysSinceDelivery: 4,
      feeRate: 0,
      feeAmount: 0,
      refundAmount: 0,
      newExportSlipId: null,
      reason: 'Khách yêu cầu đổi hàng.',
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
    })
    expect(result.record).toBeNull()
    expect(result.error).toContain('chưa hỗ trợ')
  })
})
