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
