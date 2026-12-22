import { z } from 'zod'

/**
 * Schema chỉ kiểm KIỂU dữ liệu và chỉ giữ các trường backend nhận (zod bỏ trường lạ). Luật nghiệp vụ (bắt buộc,
 * độ dài, định dạng) để backend kiểm để có một nguồn sự thật và thông báo tiếng Việt.
 */
const str = z.string().nullish()
const num = z.number().nullish()

export const loginBody = z.object({ username: z.string().min(1).max(100), password: z.string().min(1).max(100) })
export const forgotBody = z.object({ email: z.string().min(1).max(100) })
export const verifyOtpBody = z.object({ email: z.string().min(1).max(100), otp: z.string().max(10) })
export const resetBody = z.object({ resetToken: z.string().min(1).max(100), newPassword: z.string().min(1).max(100) })

export const productBody = z.object({
  code: str,
  name: str,
  groupId: num,
  unit: str,
  defaultPriceIn: num,
  defaultPriceOut: num,
  defaultRentPricePerDay: num,
  minStock: num,
  hasSerial: z.boolean().nullish(),
  warrantyMonths: num,
  description: str,
})

export const groupBody = z.object({ code: str, name: str, description: str })

export const supplierBody = z.object({
  code: str,
  name: str,
  taxCode: str,
  address: str,
  phoneFax: str,
  email: str,
  bankAccountNo: str,
  bankAccountName: str,
  bankName: str,
  note: str,
})

export const customerBody = z.object({
  code: str,
  name: str,
  customerType: z.enum(['RETAIL', 'BUSINESS']).nullish(),
  taxCode: str,
  idCardNo: str,
  address: str,
  phone: str,
  email: str,
  note: str,
})

/** Query phân trang chung. Backend chặn size ≤ 100; BFF chặn thấp hơn vì còn gọi thêm tồn kho cho mỗi dòng. */
export const MAX_PAGE_SIZE = 50
export const pageQuery = z.object({
  page: z.coerce.number().int().min(0).default(0),
  size: z.coerce.number().int().min(1).max(MAX_PAGE_SIZE).default(20),
  keyword: z.string().max(100).optional(),
  sort: z
    .string()
    .regex(/^[A-Za-z]{1,30}(,(asc|desc))?$/)
    .optional(),
})

export const productQuery = pageQuery.extend({
  groupId: z.coerce.number().int().positive().optional(),
  hasSerial: z.enum(['true', 'false']).optional(),
  tab: z.enum(['all', 'serial', 'low-stock']).default('all'),
})

export const customerQuery = pageQuery.extend({ customerType: z.enum(['RETAIL', 'BUSINESS']).optional() })

export const idParam = z.object({ id: z.coerce.number().int().positive() })

/** Số tài khoản / CCCD bị che có dạng ******6789 (luôn bắt đầu bằng '*'); gửi lại sẽ ghi đè số thật. */
export function isMasked(value: string | null | undefined): boolean {
  return typeof value === 'string' && value.startsWith('*')
}

const bool = z.boolean().nullish()
const isoDate = z.string().regex(/^\d{4}-\d{2}-\d{2}$/)

// ---- Phiếu nhập (procurement-service)
export const receiptQuery = pageQuery.omit({ keyword: true }).extend({
  q: z.string().max(100).optional(),
  warehouseId: z.coerce.number().int().positive().optional(),
  supplierId: z.coerce.number().int().positive().optional(),
  status: z.enum(['DRAFT', 'CONFIRMED', 'CANCELLED']).optional(),
  from: isoDate.optional(),
  to: isoDate.optional(),
})

export const receiptBody = z.object({
  warehouseId: num,
  sourceType: z.enum(['SUPPLIER', 'RETAIL_CUSTOMER', 'OTHER']).nullish(),
  supplierId: num,
  customerId: num,
  receiptDate: str,
  contractNo: str,
  trackingNo: str,
  bankPaymentRef: str,
  vatRate: z.enum(['NONE', '0', '5', '8', '10']).nullish(),
  note: str,
  lines: z
    .array(
      z.object({
        productId: num,
        qty: num,
        unitPrice: num,
        serials: z.array(z.string()).max(1000).nullish(),
        conditionNote: str,
      }),
    )
    .max(200)
    .nullish(),
})

// ---- Người dùng & phân quyền (identity-service)
export const userQuery = pageQuery.extend({
  role: z.string().regex(/^[A-Z_]{1,30}$/).optional(),
  active: z.enum(['true', 'false']).optional(),
  warehouseId: z.coerce.number().int().positive().optional(),
})

const warehouseAccess = z.array(z.object({ warehouseId: num, canWrite: bool })).max(100)

export const userCreateBody = z.object({
  username: str,
  email: str,
  fullName: str,
  phone: str,
  role: str,
  password: str,
  warehouses: warehouseAccess.nullish(),
  defaultWarehouseId: num,
})

export const userUpdateBody = z.object({ email: str, fullName: str, phone: str, role: str })
export const userStatusBody = z.object({ active: bool, unlock: bool })
export const assignWarehousesBody = z.object({ warehouses: warehouseAccess.nullish(), defaultWarehouseId: num })
export const resetPasswordBody = z.object({ newPassword: z.string().max(100) })

const day = z.string().regex(/^\d{4}-\d{2}-\d{2}$/)
const code = z.string().regex(/^[A-Za-z_]{1,40}$/)

/** #73 nhật ký thao tác: chỉ chuyển các bộ lọc backend nhận. */
export const auditLogQuery = z.object({
  page: z.coerce.number().int().min(0).default(0),
  size: z.coerce.number().int().min(1).max(MAX_PAGE_SIZE).default(20),
  from: day.optional(),
  to: day.optional(),
  username: z.string().max(100).optional(),
  userId: z.coerce.number().int().positive().optional(),
  service: z.string().regex(/^[a-z-]{1,40}$/).optional(),
  action: code.optional(),
  entity: code.optional(),
  entityId: z.string().max(64).optional(),
  sort: z.enum(['asc', 'desc']).optional(),
})

/** #71 lịch sử backup. */
export const backupQuery = z.object({
  page: z.coerce.number().int().min(0).default(0),
  size: z.coerce.number().int().min(1).max(MAX_PAGE_SIZE).default(20),
  status: z.enum(['RUNNING', 'SUCCESS', 'FAILED']).optional(),
  triggerType: z.enum(['AUTO', 'MANUAL']).optional(),
})

export const longIdParam = z.object({ id: z.coerce.number().int().positive() })
