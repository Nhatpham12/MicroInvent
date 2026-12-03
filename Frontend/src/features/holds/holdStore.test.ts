// Runtime validation coverage for manual inventory holds.
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { holdProducts, holdWarehouses, useHoldStore } from './holdStore'

describe('manual inventory holds', () => {
  beforeEach(() => {
    useHoldStore.setState({ holds: [] })
  })

  afterEach(() => {
    useHoldStore.setState({ holds: [] })
  })

  it('creates a manual hold and releases it', () => {
    const product = holdProducts.find((item) => !item.hasSerial && item.stockAvailable > 0)
    const warehouse = holdWarehouses[0]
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
    const product = holdProducts.find((item) => !item.hasSerial && item.stockAvailable > 0)
    const warehouse = holdWarehouses[0]
    expect(product).toBeDefined()
    expect(warehouse).toBeDefined()
    if (!product || !warehouse) throw new Error('Sample product and warehouse data are required.')

    const result = useHoldStore.getState().create({
      productId: product.id,
      warehouseId: warehouse.id,
      qty: product.stockAvailable + 1,
      serials: [],
      customerId: null,
      customerName: '',
      expiresAt: null,
    })

    expect(result.error).toContain('tồn khả dụng')
    expect(useHoldStore.getState().holds).toHaveLength(0)
  })
})
