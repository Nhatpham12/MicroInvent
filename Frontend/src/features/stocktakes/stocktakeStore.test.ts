import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { authenticateMockUser, clearMockSession } from '../auth/mockAuth'
import {
  getWarehouseTransactionLock,
  stocktakeDifference,
  useStocktakeStore,
} from './stocktakeStore'

function serialsFor(item: { hasSerial: boolean; productCode: string }, qty: number) {
  return item.hasSerial
    ? Array.from({ length: qty }, (_, index) => `SN-${item.productCode}-${index + 1}`)
    : []
}

describe('stocktakes', () => {
  let initialStocktakes: ReturnType<typeof useStocktakeStore.getState>['stocktakes']
  const sessionValues = new Map<string, string>()

  beforeEach(() => {
    sessionValues.clear()
    vi.stubGlobal('localStorage', {
      getItem: (key: string) => sessionValues.get(key) ?? null,
      setItem: (key: string, value: string) => sessionValues.set(key, value),
      removeItem: (key: string) => sessionValues.delete(key),
    })
    initialStocktakes = useStocktakeStore.getState().stocktakes
    authenticateMockUser('manager', '123456')
    useStocktakeStore.setState({ stocktakes: [] })
  })

  afterEach(() => {
    useStocktakeStore.setState({ stocktakes: initialStocktakes })
    clearMockSession()
    vi.unstubAllGlobals()
  })

  it('creates a stock snapshot and calculates count differences', () => {
    const result = useStocktakeStore.getState().create({
      warehouseId: 1,
      productIds: [1, 2],
      lockTransactions: false,
      note: 'Kiểm kê khu vực A',
    })
    expect(result.record).not.toBeNull()
    if (!result.record) throw new Error('The stocktake should be created.')

    expect(result.record.items).toHaveLength(2)
    expect(result.record.items[0].actualQty).toBeNull()
    expect(useStocktakeStore.getState().saveCounts(result.record.id, [
      {
        productId: 1,
        actualQty: result.record.items[0].systemQty + 2,
        scannedSerials: serialsFor(result.record.items[0], result.record.items[0].systemQty + 2),
        note: '',
      },
      {
        productId: 2,
        actualQty: result.record.items[1].systemQty,
        scannedSerials: serialsFor(result.record.items[1], result.record.items[1].systemQty),
        note: '',
      },
    ])).toBeNull()
    expect(stocktakeDifference(useStocktakeStore.getState().stocktakes[0].items[0])).toBe(2)
  })

  it('requires all items to be counted before submission and unlocks after approval', () => {
    const result = useStocktakeStore.getState().create({
      warehouseId: 2,
      productIds: [1, 2],
      lockTransactions: true,
      note: '',
    })
    expect(result.record).not.toBeNull()
    if (!result.record) throw new Error('The stocktake should be created.')

    expect(useStocktakeStore.getState().submit(result.record.id)).toContain('tất cả sản phẩm')
    expect(useStocktakeStore.getState().saveCounts(result.record.id, result.record.items.map((item) => ({
      productId: item.productId,
      actualQty: item.systemQty,
      scannedSerials: serialsFor(item, item.systemQty),
      note: '',
    })))).toBeNull()
    expect(useStocktakeStore.getState().submit(result.record.id)).toBeNull()
    expect(useStocktakeStore.getState().approve(result.record.id)).toContain('không được tự duyệt')
    authenticateMockUser('manager2', '123456')
    expect(useStocktakeStore.getState().approve(result.record.id)).toBeNull()
    const completed = useStocktakeStore.getState().stocktakes[0]
    expect(completed.status).toBe('COMPLETED')
    expect(completed.lockTransactions).toBe(false)
  })

  it('rejects serial counts that do not match the entered quantity', () => {
    const result = useStocktakeStore.getState().create({
      warehouseId: 1,
      productIds: [2],
      lockTransactions: false,
      note: '',
    })
    expect(result.record).not.toBeNull()
    if (!result.record) throw new Error('The stocktake should be created.')

    expect(useStocktakeStore.getState().saveCounts(result.record.id, [{
      productId: 2,
      actualQty: 2,
      scannedSerials: ['SN-ONLY-ONE'],
      note: '',
    }])).toContain('serial')
  })

  it('prevents a second open stocktake for the same warehouse and exposes transaction locks', () => {
    const result = useStocktakeStore.getState().create({
      warehouseId: 3,
      productIds: [1],
      lockTransactions: true,
      note: '',
    })
    expect(result.record).not.toBeNull()
    if (!result.record) throw new Error('The stocktake should be created.')

    expect(getWarehouseTransactionLock(3)?.id).toBe(result.record.id)
    expect(useStocktakeStore.getState().create({
      warehouseId: 3,
      productIds: [2],
      lockTransactions: false,
      note: '',
    }).error).toContain('chưa hoàn tất')
  })
})
