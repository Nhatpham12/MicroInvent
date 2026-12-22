// Runtime validation coverage for rental and return workflows.
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { rentalProducts, useRentalStore } from './rentalStore'

function currentLocalDate() {
  const date = new Date()
  date.setMinutes(date.getMinutes() - date.getTimezoneOffset())
  return date.toISOString().slice(0, 10)
}

function createContract(productId: number, qty = 2, serials: string[] = []) {
  const result = useRentalStore.getState().create({
    rentalType: serials.length ? 'LOAN' : 'RENT',
    warehouseId: 1,
    customerId: 1,
    startDate: '2026-01-01',
    dueDate: '2030-01-01',
    depositAmount: 100_000,
    note: '',
    items: [{ productId, qty, dailyRate: serials.length ? 0 : 1_000, serials }],
  })
  if (result.error || !result.contract) throw new Error(result.error ?? 'Rental contract was not created.')
  return result.contract
}

describe('rental returns', () => {
  beforeEach(() => {
    useRentalStore.setState({ contracts: [], returns: [] })
  })

  afterEach(() => {
    useRentalStore.setState({ contracts: [], returns: [] })
  })

  it('supports partial returns and closes the contract when all items are returned', () => {
    const product = rentalProducts(1, []).find((item) => !item.hasSerial && item.available >= 2)
    expect(product).toBeDefined()
    if (!product) throw new Error('Sample non-serial product is required.')

    const contract = createContract(product.id)
    const returnLine = {
      itemId: contract.items[0].id,
      qty: 1,
      serials: [],
      condition: 'GOOD' as const,
    }

    expect(useRentalStore.getState().processReturn({
      contractId: contract.id,
      returnWarehouseId: 2,
      returnDate: currentLocalDate(),
      penaltyAmount: 0,
      depositDeducted: 0,
      note: '',
      items: [returnLine],
    })).toBeNull()
    expect(useRentalStore.getState().contracts[0].status).toBe('PARTIAL_RETURNED')

    expect(useRentalStore.getState().processReturn({
      contractId: contract.id,
      returnWarehouseId: 2,
      returnDate: currentLocalDate(),
      penaltyAmount: 0,
      depositDeducted: 0,
      note: '',
      items: [returnLine],
    })).toBeNull()
    expect(useRentalStore.getState().contracts[0].status).toBe('RETURNED')
    expect(useRentalStore.getState().returns).toHaveLength(2)
  })

  it('rejects serials that are not assigned to the rental item', () => {
    const product = rentalProducts(1, []).find((item) => item.hasSerial)
    expect(product).toBeDefined()
    if (!product) throw new Error('Sample serial-tracked product is required.')

    const contract = createContract(product.id, 1, ['SN-RENT-001'])
    const result = useRentalStore.getState().processReturn({
      contractId: contract.id,
      returnWarehouseId: 1,
      returnDate: currentLocalDate(),
      penaltyAmount: 0,
      depositDeducted: 0,
      note: '',
      items: [{
        itemId: contract.items[0].id,
        qty: 1,
        serials: ['SN-WRONG-001'],
        condition: 'GOOD',
      }],
    })

    expect(result).toContain('Serial trả')
    expect(useRentalStore.getState().contracts[0].items[0].returnedQty).toBe(0)
  })

  it('rejects a serial already held by another open rental and compares serials case-insensitively on return', () => {
    const product = rentalProducts(1, []).find((item) => item.hasSerial)
    expect(product).toBeDefined()
    if (!product) throw new Error('Sample serial-tracked product is required.')

    const contract = createContract(product.id, 1, ['SN-RENT-001'])
    const duplicate = useRentalStore.getState().create({
      rentalType: 'LOAN',
      warehouseId: 1,
      customerId: 1,
      startDate: '2026-01-01',
      dueDate: '2030-01-01',
      depositAmount: 0,
      note: '',
      items: [{ productId: product.id, qty: 1, dailyRate: 0, serials: ['sn-rent-001'] }],
    })
    expect(duplicate.contract).toBeNull()
    expect(duplicate.error).toContain('đang được giữ')

    expect(useRentalStore.getState().processReturn({
      contractId: contract.id,
      returnWarehouseId: 1,
      returnDate: currentLocalDate(),
      penaltyAmount: 0,
      depositDeducted: 0,
      note: '',
      items: [{
        itemId: contract.items[0].id,
        qty: 1,
        serials: ['sn-rent-001'],
        condition: 'GOOD',
      }],
    })).toBeNull()
  })

  it('returns good items to the receiving warehouse availability', () => {
    const product = rentalProducts(1, []).find((item) => !item.hasSerial && item.available > 0)
    expect(product).toBeDefined()
    if (!product) throw new Error('Sample non-serial product with stock is required.')
    const sourceBefore = product.available
    const destinationBefore = rentalProducts(2, []).find((item) => item.id === product.id)?.available ?? 0
    const contract = createContract(product.id, 1)

    expect(useRentalStore.getState().processReturn({
      contractId: contract.id,
      returnWarehouseId: 2,
      returnDate: currentLocalDate(),
      penaltyAmount: 0,
      depositDeducted: 0,
      note: '',
      items: [{ itemId: contract.items[0].id, qty: 1, serials: [], condition: 'GOOD' }],
    })).toBeNull()

    const contracts = useRentalStore.getState().contracts
    expect(rentalProducts(1, contracts).find((item) => item.id === product.id)?.available).toBe(sourceBefore - 1)
    expect(rentalProducts(2, contracts).find((item) => item.id === product.id)?.available).toBe(destinationBefore + 1)
  })

  it('does not make damaged returned items available at the receiving warehouse', () => {
    const product = rentalProducts(1, []).find((item) => !item.hasSerial && item.available > 0)
    expect(product).toBeDefined()
    if (!product) throw new Error('Sample non-serial product with stock is required.')
    const sourceBefore = product.available
    const destinationBefore = rentalProducts(2, []).find((item) => item.id === product.id)?.available ?? 0
    const contract = createContract(product.id, 1)

    expect(useRentalStore.getState().processReturn({
      contractId: contract.id,
      returnWarehouseId: 2,
      returnDate: currentLocalDate(),
      penaltyAmount: 0,
      depositDeducted: 0,
      note: '',
      items: [{ itemId: contract.items[0].id, qty: 1, serials: [], condition: 'DAMAGED' }],
    })).toBeNull()

    const contracts = useRentalStore.getState().contracts
    expect(rentalProducts(1, contracts).find((item) => item.id === product.id)?.available).toBe(sourceBefore - 1)
    expect(rentalProducts(2, contracts).find((item) => item.id === product.id)?.available).toBe(destinationBefore)
  })

  it('rejects impossible return dates without changing the contract', () => {
    const product = rentalProducts(1, []).find((item) => !item.hasSerial && item.available > 0)
    expect(product).toBeDefined()
    if (!product) throw new Error('Sample non-serial product with stock is required.')
    const contract = createContract(product.id, 1)

    const error = useRentalStore.getState().processReturn({
      contractId: contract.id,
      returnWarehouseId: 1,
      returnDate: '2026-02-31',
      penaltyAmount: 0,
      depositDeducted: 0,
      note: '',
      items: [{ itemId: contract.items[0].id, qty: 1, serials: [], condition: 'GOOD' }],
    })

    expect(error).toBe('Ngày nhận trả phải nằm từ ngày bắt đầu đến hôm nay.')
    expect(useRentalStore.getState().returns).toHaveLength(0)
    expect(useRentalStore.getState().contracts[0].items[0].returnedQty).toBe(0)
  })

  it('updates returned item quantities and contract status atomically', () => {
    const product = rentalProducts(1, []).find((item) => !item.hasSerial && item.available > 0)
    expect(product).toBeDefined()
    if (!product) throw new Error('Sample non-serial product with stock is required.')
    const contract = createContract(product.id, 1)
    const observed: { status: string; returnedQty: number }[] = []
    const unsubscribe = useRentalStore.subscribe((state) => {
      const current = state.contracts.find((item) => item.id === contract.id)
      if (current) observed.push({
        status: current.status,
        returnedQty: current.items[0].returnedQty,
      })
    })

    const error = useRentalStore.getState().processReturn({
      contractId: contract.id,
      returnWarehouseId: 1,
      returnDate: currentLocalDate(),
      penaltyAmount: 0,
      depositDeducted: 0,
      note: '',
      items: [{ itemId: contract.items[0].id, qty: 1, serials: [], condition: 'GOOD' }],
    })
    unsubscribe()

    expect(error).toBeNull()
    expect(observed).toEqual([{ status: 'RETURNED', returnedQty: 1 }])
  })
})
