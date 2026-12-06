import { catalogConfigs } from '../catalog/catalogData'
import { warehouseSeed } from '../warehouses/warehouseStore'

const products = catalogConfigs.products.seed

export function stockAt(productId: number, warehouseId: number) {
  const product = products.find((item) => item.id === productId)
  const warehouseIndex = warehouseSeed.findIndex((warehouse) => warehouse.id === warehouseId)
  if (!product || warehouseIndex < 0) return 0

  const total = Math.max(0, Number(product.stockAvailable ?? 0))
  const each = Math.floor(total / warehouseSeed.length)
  const remainder = total % warehouseSeed.length
  return each + (warehouseIndex < remainder ? 1 : 0)
}
