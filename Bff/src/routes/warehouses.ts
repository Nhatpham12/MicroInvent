import type { FastifyRequest } from 'fastify'
import type { UpstreamResult } from '../envelope.js'
import type { CallOptions } from '../gateway.js'
import type { Session } from '../session.js'

export type WarehouseRef = { id: number; code: string; name: string }
type Call = (req: FastifyRequest, session: Session, method: string, path: string, extra?: CallOptions) => Promise<UpstreamResult>

/**
 * Danh sách kho người dùng được xem (id, mã, tên) để ghép tên kho vào phiếu / người dùng và đổ ô chọn kho.
 * Một hệ thống chỉ có vài kho nên lấy một trang 100 là đủ. inventory-service lỗi thì trả undefined: route
 * vẫn trả dữ liệu chính, chỉ thiếu tên kho.
 */
export async function loadWarehouses(call: Call, req: FastifyRequest, session: Session): Promise<WarehouseRef[] | undefined> {
  const result = await call(req, session, 'GET', '/api/v1/warehouses', { query: { size: 100 }, headers: {} })
  const content = (result.body.data as { content?: WarehouseRef[] } | undefined)?.content
  if (!result.body.success || !Array.isArray(content)) return undefined
  return content.map(({ id, code, name }) => ({ id, code, name }))
}

/** Tra kho theo id; không thấy (hoặc không tải được danh sách) thì null. */
export function warehouseOf(list: WarehouseRef[] | undefined, id: number | null | undefined): WarehouseRef | null {
  return (id != null && list?.find((w) => w.id === id)) || null
}
