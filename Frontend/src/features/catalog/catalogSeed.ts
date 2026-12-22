// Dữ liệu mẫu danh mục cho các màn còn chạy mock (phiếu nhập / xuất, giữ hàng, chuyển kho, kiểm kê, báo cáo, bảo hành).
// Màn Danh mục (CatalogPage) đã lấy dữ liệu thật qua BFF; khi các màn này nối API thì bỏ file này.
import type { CatalogKind } from './catalogData'

export type CatalogSeedRow = {
  id: number
  code: string
  name: string
  [key: string]: string | number | boolean
}

const groupNames = ['Phụ kiện', 'Thiết bị ngoại vi', 'Lưu trữ', 'Mạng', 'Màn hình']
const productNames = [
  'Cáp HDMI 2m',
  'Chuột không dây',
  'Bàn phím cơ',
  'Màn hình 24 inch',
  'Ổ cứng SSD 512GB',
  'Router Wi-Fi 6',
  'Webcam Full HD',
  'Tai nghe Bluetooth',
  'Hub USB-C 7 cổng',
  'Ổ cứng di động 1TB',
  'Bộ phát Wi-Fi Mesh',
  'Microphone USB',
]
const companies = [
  'Công ty An Phát',
  'Cửa hàng Minh Khoa',
  'Công ty Việt Tiến',
  'Công ty Hoàng Long',
  'Công ty Sao Mai',
  'Công ty Đại Việt',
  'Công ty Bình Minh',
]

const productSeed: CatalogSeedRow[] = productNames.map((name, index) => ({
  id: index + 1,
  code: `SP-${String(index + 1).padStart(4, '0')}`,
  name,
  group: groupNames[index % groupNames.length],
  unit: index % 3 === 0 ? 'Bộ' : 'Cái',
  defaultPriceIn: 180_000 + index * 75_000,
  defaultPriceOut: 240_000 + index * 95_000,
  hasSerial: index % 3 !== 0,
  warrantyMonths: index % 3 === 0 ? 6 : 12,
  minStock: 5 + (index % 4) * 5,
  stockAvailable: index % 4 === 0 ? 2 : 18 + index * 3,
}))

const groupSeed: CatalogSeedRow[] = groupNames.map((name, index) => ({
  id: index + 1,
  code: `NSP-${String(index + 1).padStart(2, '0')}`,
  name,
  productCount: 12 + index * 7,
  createdAt: `0${index + 1}/11/2026`,
}))

const supplierSeed: CatalogSeedRow[] = companies.map((name, index) => ({
  id: index + 1,
  code: `NCC-${String(index + 1).padStart(3, '0')}`,
  name,
  taxCode: `01012345${String(index + 1).padStart(2, '0')}`,
  phoneFax: `028 38${String(1000 + index).slice(-4)}`,
  email: `contact${index + 1}@example.com`,
  address: `Quận ${index + 1}, TP. Hồ Chí Minh`,
}))

const customerSeed: CatalogSeedRow[] = companies.map((name, index) => ({
  id: index + 1,
  code: `KH-${String(index + 1).padStart(3, '0')}`,
  name,
  customerType: index % 2 === 0 ? 'BUSINESS' : 'RETAIL',
  taxCode: index % 2 === 0 ? `03012345${String(index + 1).padStart(2, '0')}` : '—',
  phone: `09${String(12345670 + index)}`,
  email: `khach${index + 1}@example.com`,
  address: `Quận ${index + 1}, TP. Hồ Chí Minh`,
}))

export const catalogSeed: Record<CatalogKind, CatalogSeedRow[]> = {
  products: productSeed,
  groups: groupSeed,
  suppliers: supplierSeed,
  customers: customerSeed,
}

export function newCatalogRows(): Record<CatalogKind, CatalogSeedRow[]> {
  return {
    products: productSeed.map((row) => ({ ...row })),
    groups: groupSeed.map((row) => ({ ...row })),
    suppliers: supplierSeed.map((row) => ({ ...row })),
    customers: customerSeed.map((row) => ({ ...row })),
  }
}
