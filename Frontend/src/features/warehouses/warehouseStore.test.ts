import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { useWarehouseStore, warehouseSeed } from './warehouseStore'

const newWarehouse = {
  code: 'Q9-02',
  name: 'Kho Thủ Đức',
  type: 'BRANCH' as const,
  address: '12 đường số 1',
  province: 'TP. Hồ Chí Minh',
  phone: '',
  email: '',
  managerUserId: null,
  color: '#123ABC',
  note: '',
}

describe('warehouse catalog', () => {
  beforeEach(() => {
    useWarehouseStore.setState({ warehouses: warehouseSeed })
  })

  afterEach(() => {
    useWarehouseStore.setState({ warehouses: warehouseSeed })
  })

  it('creates a normalized warehouse and prevents duplicate codes', () => {
    const created = useWarehouseStore.getState().create({ ...newWarehouse, code: ' q9-02 ' })
    expect(created.error).toBeNull()
    expect(created.warehouse?.code).toBe('Q9-02')
    expect(created.warehouse?.isDefault).toBe(false)
    expect(useWarehouseStore.getState().create(newWarehouse).error).toContain('đã tồn tại')
  })

  it('keeps the warehouse code immutable and allows only active warehouses to become default', () => {
    const created = useWarehouseStore.getState().create(newWarehouse)
    expect(created.warehouse).not.toBeNull()
    if (!created.warehouse) throw new Error('The warehouse should be created.')

    expect(useWarehouseStore.getState().update(created.warehouse.id, { ...newWarehouse, code: 'CHANGED' })).toBeNull()
    expect(useWarehouseStore.getState().warehouses.find((item) => item.id === created.warehouse?.id)?.code).toBe('Q9-02')
    expect(useWarehouseStore.getState().changeStatus(created.warehouse.id, 'SUSPENDED')).toBeNull()
    expect(useWarehouseStore.getState().setDefault(created.warehouse.id)).toContain('đang hoạt động')
  })

  it('requires a clean close check and prevents suspending the default warehouse', () => {
    const created = useWarehouseStore.getState().create(newWarehouse)
    expect(created.warehouse).not.toBeNull()
    if (!created.warehouse) throw new Error('The warehouse should be created.')

    expect(useWarehouseStore.getState().changeStatus(created.warehouse.id, 'CLOSED', [{
      type: 'ACTIVE_HOLDS',
      count: 1,
      message: 'Còn lượt giữ hàng',
    }])).toContain('Còn lượt giữ hàng')
    expect(useWarehouseStore.getState().changeStatus(1, 'SUSPENDED')).toContain('kho mặc định')
    expect(useWarehouseStore.getState().changeStatus(created.warehouse.id, 'CLOSED')).toBeNull()
  })
})
