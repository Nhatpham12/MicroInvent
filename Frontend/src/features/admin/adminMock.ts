import type { AuditLog, BackupLog } from './adminApi'

// Dữ liệu mẫu đúng khuôn API report-service (GET /audit-logs, GET /admin/backups).
const users = [
  { userId: 1, username: 'admin' },
  { userId: 3, username: 'thukho.hn' },
  { userId: 4, username: 'banhang.hn' },
  { userId: 2, username: 'quanly' },
]
const warehouses = [
  { warehouseId: 1, warehouseCode: 'HN01', warehouseName: 'Kho Hà Nội' },
  { warehouseId: 2, warehouseCode: 'DN01', warehouseName: 'Kho Đà Nẵng' },
  { warehouseId: 3, warehouseCode: 'HCM01', warehouseName: 'Kho TP. Hồ Chí Minh' },
]
const samples: Array<Pick<AuditLog, 'service' | 'action' | 'entity'> & { withWarehouse: boolean }> = [
  { service: 'identity-service', action: 'LOGIN', entity: 'USER', withWarehouse: false },
  { service: 'identity-service', action: 'LOCK', entity: 'USER', withWarehouse: false },
  { service: 'sales-service', action: 'PAYMENT_IN', entity: 'PAYMENT', withWarehouse: true },
  { service: 'catalog-service', action: 'UPDATE', entity: 'PRODUCT', withWarehouse: false },
  { service: 'procurement-service', action: 'CREATE', entity: 'RECEIPT', withWarehouse: true },
  { service: 'procurement-service', action: 'CONFIRM', entity: 'RECEIPT', withWarehouse: true },
  { service: 'sales-service', action: 'CREATE', entity: 'EXPORT_SLIP', withWarehouse: true },
  { service: 'sales-service', action: 'EXPORT', entity: 'EXPORT_SLIP', withWarehouse: true },
  { service: 'report-service', action: 'EXPORT', entity: 'REPORT_EXPORT', withWarehouse: false },
  { service: 'report-service', action: 'BACKUP', entity: 'BACKUP', withWarehouse: false },
]

export const mockAuditLogs: AuditLog[] = Array.from({ length: 48 }, (_, i) => {
  const s = samples[i % samples.length]
  const u = users[i % users.length]
  const w = warehouses[i % warehouses.length]
  const created = new Date(Date.UTC(2026, 10, 30, 9, 0) - i * 47 * 60_000)
  const isUpdate = s.action === 'UPDATE'
  return {
    id: 500 - i,
    ...u,
    warehouseId: s.withWarehouse ? w.warehouseId : null,
    warehouseCode: s.withWarehouse ? w.warehouseCode : null,
    warehouseName: s.withWarehouse ? w.warehouseName : null,
    ...s,
    entityId: s.entity === 'USER' ? String(u.userId) : String(100 + i),
    before: isUpdate ? { defaultPriceOut: 1250000, minStock: 10 } : null,
    after: isUpdate
      ? { defaultPriceOut: 1290000, minStock: 12 }
      : s.action === 'LOGIN'
        ? null
        : { code: `${s.entity.slice(0, 2)}-${100 + i}`, status: s.action === 'CREATE' ? 'DRAFT' : 'DONE' },
    ipAddress: `113.160.${i % 20}.${10 + i}`,
    createdAt: created.toISOString().slice(0, 19),
  }
})

const dbs = ['identity', 'catalog', 'inventory', 'procurement', 'sales', 'rental', 'report', 'notification', 'file'].map(
  (s) => `${s}_tigernet`,
)

export const mockBackups: BackupLog[] = Array.from({ length: 12 }, (_, i) => {
  const day = new Date(Date.UTC(2026, 10, 29 - i, 19, 0))
  const failed = i === 4
  const stamp = day.toISOString().slice(0, 10).replace(/-/g, '')
  return {
    id: 40 - i,
    triggerType: i % 5 === 2 ? 'MANUAL' : 'AUTO',
    status: failed ? 'FAILED' : 'SUCCESS',
    fileName: failed ? null : `backup_tigernet_${stamp}_020000.sql.gz`,
    fileExists: !failed && i < 10,
    databases: dbs,
    sizeBytes: failed ? null : 4_200_000 - i * 61_000,
    durationSeconds: failed ? 2 : 6 + (i % 3),
    error: failed ? 'mysqldump: Got error: 2013: Lost connection to server during query' : null,
    startedAt: day.toISOString().slice(0, 19),
    finishedAt: new Date(day.getTime() + 7000).toISOString().slice(0, 19),
    triggeredBy: i % 5 === 2 ? 1 : null,
  }
})
