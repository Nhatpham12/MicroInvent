import { create } from 'zustand'
import { catalogConfigs } from '../catalog/catalogData'
import { warehouseSeed } from '../warehouses/warehouseStore'

const products = catalogConfigs.products.seed

export type InventoryMovement = {
  productId: number
  warehouseId: number
  quantity: number
}

type MockInventoryStore = {
  movements: Record<string, InventoryMovement[]>
  applyMovements: (reference: string, movements: InventoryMovement[]) => void
  resetMovements: () => void
}

export const useMockInventoryStore = create<MockInventoryStore>((set) => ({
  movements: {},
  applyMovements: (reference, movements) => set((state) => ({
    movements: { ...state.movements, [reference]: movements },
  })),
  resetMovements: () => set({ movements: {} }),
}))

export function applyInventoryMovements(reference: string, movements: InventoryMovement[]) {
  useMockInventoryStore.getState().applyMovements(reference, movements)
}

export function stockAt(productId: number, warehouseId: number) {
  const product = products.find((item) => item.id === productId)
  const warehouseIndex = warehouseSeed.findIndex((warehouse) => warehouse.id === warehouseId)
  if (!product || warehouseIndex < 0) return 0

  const total = Math.max(0, Number(product.stockAvailable ?? 0))
  const each = Math.floor(total / warehouseSeed.length)
  const remainder = total % warehouseSeed.length
  const baseline = each + (warehouseIndex < remainder ? 1 : 0)
  const movement = Object.values(useMockInventoryStore.getState().movements)
    .flat()
    .filter((item) => item.productId === productId && item.warehouseId === warehouseId)
    .reduce((sum, item) => sum + item.quantity, 0)
  return Math.max(0, baseline + movement)
}
