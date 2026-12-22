// Runtime validation coverage for manual inventory holds.
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { getExportAvailable, useExportStore } from '../exports/exportStore'
import { holdAvailable, holdProducts, holdWarehouses, useHoldStore } from './holdStore'
import { transferProducts, useTransferStore } from '../transfers/transferStore'
import { useMockInventoryStore } from '../inventory/mockInventory'

describe('manual inventory holds', () => {
  beforeEach(() => {
    useHoldStore.setState({ holds: [] })
    useExportStore.setState({ slips: useExportStore.getInitialState().slips })
    useTransferStore.setState({ transfers: useTransferStore.getInitialState().transfers })
    useMockInventoryStore.getState().resetMovements()
  })

  afterEach(() => {
    useHoldStore.setState({ holds: [] })
    useExportStore.setState({ slips: useExportStore.getInitialState().slips })
    useTransferStore.setState({ transfers: useTransferStore.getInitialState().transfers })
    useMockInventoryStore.getState().resetMovements()
  })

  it('creates a manual hold and releases it', () => {
    const warehouse = holdWarehouses.find((item) => item.id === 3)
    const product = holdProducts.find((item) => !item.hasSerial && holdAvailable([], item.id, warehouse?.id ?? 0) > 0)
    expect(product).toBeDefined()
    expect(warehouse).toBeDefined()
    if (!product || !warehouse) throw new Error('Sample product and warehouse data are required.')

    const result = useHoldStore.getState().create({
      productId: product.id,
      warehouseId: warehouse.id,
      qty: 1,
      serials: [],
      customerId: null,
      customerName: '',
      expiresAt: null,
    })

    expect(result.error).toBeNull()
    const hold = useHoldStore.getState().holds[0]
    expect(hold).toMatchObject({
      productId: product.id,
      warehouseId: warehouse.id,
      qty: 1,
      refType: 'MANUAL',
      status: 'ACTIVE',
    })

    expect(useHoldStore.getState().release(hold.id)).toBeNull()
    expect(useHoldStore.getState().holds[0].status).toBe('RELEASED')
  })

  it('rejects a hold that exceeds available stock', () => {
    const warehouse = holdWarehouses.find((item) => item.id === 3)
    const product = holdProducts.find((item) => !item.hasSerial && holdAvailable([], item.id, warehouse?.id ?? 0) > 0)
    expect(product).toBeDefined()
    expect(warehouse).toBeDefined()
    if (!product || !warehouse) throw new Error('Sample product and warehouse data are required.')

    const result = useHoldStore.getState().create({
      productId: product.id,
      warehouseId: warehouse.id,
      qty: holdAvailable([], product.id, warehouse.id) + 1,
      serials: [],
      customerId: null,
      customerName: '',
      expiresAt: null,
    })

    expect(result.error).toContain('tồn khả dụng')
    expect(useHoldStore.getState().holds).toHaveLength(0)
  })

  it('blocks new holds in a warehouse locked for stocktake', () => {
    const product = holdProducts[0]
    const result = useHoldStore.getState().create({
      productId: product.id,
      warehouseId: 2,
      qty: 1,
      serials: product.hasSerial ? ['SN-LOCKED'] : [],
      customerId: null,
      customerName: '',
      expiresAt: null,
    })

    expect(result.error).toContain('đang khóa')
    expect(useHoldStore.getState().holds).toHaveLength(0)
  })

  it('uses the same available quantity for holds, exports, and transfers', () => {
    const productId = 10
    const warehouseId = 1
    const availableBefore = holdAvailable([], productId, warehouseId)
    expect(availableBefore).toBeGreaterThan(1)
    const result = useHoldStore.getState().create({
      productId,
      warehouseId,
      qty: 1,
      serials: [],
      customerId: null,
      customerName: '',
      expiresAt: null,
    })

    expect(result.error).toBeNull()
    expect(holdAvailable(useHoldStore.getState().holds, productId, warehouseId)).toBe(availableBefore - 1)
    expect(getExportAvailable(productId, warehouseId)).toBe(availableBefore - 1)
    expect(transferProducts(warehouseId).find((item) => item.id === productId)?.available).toBe(availableBefore - 1)
  })

  it('rejects a new hold whose expiry is already in the past', () => {
    const result = useHoldStore.getState().create({
      productId: 10,
      warehouseId: 1,
      qty: 1,
      serials: [],
      customerId: null,
      customerName: '',
      expiresAt: '2020-01-01T12:00',
    })
    expect(result.error).toContain('sau thời điểm hiện tại')
    expect(useHoldStore.getState().holds).toHaveLength(0)
  })
})
