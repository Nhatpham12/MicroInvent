import { create } from 'zustand'
import { mockSessionUser } from '../auth/mockSession'
import { useExportStore } from '../exports/exportStore'
import type { ExportSlip } from '../exports/exportStore'
import { useReceiptStore } from '../receipts/receiptStore'
import type { Receipt } from '../receipts/receiptStore'

export type PaymentReferenceType = 'RECEIPT' | 'EXPORT_SLIP'
export type PaymentDirection = 'IN' | 'OUT'
export type PaymentMethod = 'CASH' | 'BANK_TRANSFER' | 'DEPOSIT_DEDUCT'

export type PaymentRecord = {
  id: number
  code: string
  refType: PaymentReferenceType
  refId: number
  refCode: string
  direction: PaymentDirection
  amount: number
  method: PaymentMethod
  bankRef: string
  paidAt: string
  note: string
  createdBy: string
  createdAt: string
}

export type PaymentCandidate = {
  refType: PaymentReferenceType
  refId: number
  code: string
  direction: PaymentDirection
  counterparty: string
  totalAmount: number
  paidAmount: number
  outstanding: number
  dueDate: string | null
  createdAt: string
  depositAvailable: number
  cashRefundAvailable: number
  actionable: boolean
  actionNote: string
}

export type CreatePaymentInput = {
  refType: PaymentReferenceType
  refId: number
  direction: PaymentDirection
  amount: number
  method: PaymentMethod
  bankRef: string
  paidAt: string
  note: string
}

type PaymentStore = {
  payments: PaymentRecord[]
  create: (input: CreatePaymentInput) => { record: PaymentRecord | null; error: string | null }
}

export function getPaymentCandidates(
  receipts: Receipt[],
  exports: ExportSlip[],
  payments: PaymentRecord[],
): PaymentCandidate[] {
  const candidates: PaymentCandidate[] = [
    ...receipts
      .filter((receipt) => receipt.sourceType === 'SUPPLIER' && receipt.status === 'CONFIRMED')
      .flatMap((receipt) => {
        const receiptPayments = payments.filter((payment) => payment.refType === 'RECEIPT' && payment.refId === receipt.id)
        const refundedBySupplier = receiptPayments
          .filter((payment) => payment.direction === 'IN')
          .reduce((sum, payment) => sum + payment.amount, 0)
        const totalPaidToSupplier = receipt.paidAmount + refundedBySupplier
        const canPaySupplier = mockSessionUser.roles.some((role) => ['ADMIN', 'MANAGER', 'ACCOUNTANT'].includes(role))
        const base = {
          refType: 'RECEIPT' as const,
          refId: receipt.id,
          code: receipt.code,
          counterparty: receipt.supplierName,
          totalAmount: receipt.totalAmount,
          paidAmount: receipt.paidAmount,
          dueDate: null,
          createdAt: receipt.createdAt,
          depositAvailable: 0,
          cashRefundAvailable: 0,
        }
        return [
          {
            ...base,
            direction: 'OUT' as const,
            outstanding: Math.max(0, receipt.totalAmount - receipt.paidAmount),
            actionable: canPaySupplier,
            actionNote: canPaySupplier ? '' : 'Chỉ kế toán, quản lý hoặc quản trị viên mới được chi tiền cho nhà cung cấp.',
          },
          {
            ...base,
            direction: 'IN' as const,
            totalAmount: totalPaidToSupplier,
            paidAmount: refundedBySupplier,
            outstanding: receipt.paidAmount,
            actionable: true,
            actionNote: '',
          },
        ]
      }),
    ...exports
      .filter((slip) => slip.exportType === 'SALE')
      .flatMap((slip) => {
        const slipPayments = payments.filter((payment) => payment.refType === 'EXPORT_SLIP' && payment.refId === slip.id)
        const depositCollected = slipPayments
          .filter((payment) => payment.direction === 'IN' && payment.method === 'DEPOSIT_DEDUCT')
          .reduce((sum, payment) => sum + payment.amount, 0)
        const totalRefunded = slipPayments
          .filter((payment) => payment.direction === 'OUT')
          .reduce((sum, payment) => sum + payment.amount, 0)
        const cashRefundAvailable = Math.max(0, slip.paidAmount)
        const base = {
          refType: 'EXPORT_SLIP' as const,
          refId: slip.id,
          code: slip.code,
          counterparty: slip.customerName || 'Khách hàng',
          totalAmount: slip.totalAmount,
          paidAmount: slip.paidAmount,
          dueDate: slip.dueDate || null,
          createdAt: slip.createdAt,
          depositAvailable: Math.max(0, slip.depositAmount - depositCollected - totalRefunded),
          cashRefundAvailable,
          actionable: true,
          actionNote: '',
        }
        const payable = ['CONFIRMED', 'EXPORTED'].includes(slip.status)
          ? [{ ...base, direction: 'IN' as const, outstanding: Math.max(0, slip.totalAmount - slip.paidAmount) }]
          : []
        const refundable = cashRefundAvailable > 0
          ? [{
              ...base,
              direction: 'OUT' as const,
              outstanding: cashRefundAvailable,
            }]
          : []
        return [...payable, ...refundable]
      }),
  ]

  return candidates.filter((candidate) => candidate.outstanding > 0)
}

function paymentStatus(paidAmount: number, totalAmount: number) {
  if (paidAmount <= 0) return 'UNPAID' as const
  return paidAmount >= totalAmount ? 'PAID' as const : 'PARTIAL' as const
}

function readCurrentCandidates(payments: PaymentRecord[]) {
  return getPaymentCandidates(
    useReceiptStore.getState().receipts,
    useExportStore.getState().slips,
    payments,
  )
}

export function getPaymentLimit(candidate: PaymentCandidate, method: PaymentMethod) {
  if (candidate.refType === 'EXPORT_SLIP') {
    if (candidate.direction === 'IN' && method === 'DEPOSIT_DEDUCT') {
      return Math.min(candidate.outstanding, candidate.depositAvailable)
    }
    if (candidate.direction === 'OUT') {
      return method === 'DEPOSIT_DEDUCT' ? 0 : candidate.cashRefundAvailable
    }
    return candidate.outstanding
  }
  return method === 'DEPOSIT_DEDUCT' ? 0 : candidate.outstanding
}

export const usePaymentStore = create<PaymentStore>((set, get) => ({
  payments: [],
  create: (input) => {
    const candidate = readCurrentCandidates(get().payments)
      .find((item) => item.refType === input.refType && item.refId === input.refId && item.direction === input.direction)
    if (!candidate) return { record: null, error: 'Không tìm thấy khoản phải thu/chi còn số dư.' }
    if (!candidate.actionable) return { record: null, error: candidate.actionNote }
    if (!Number.isFinite(input.amount) || input.amount <= 0) {
      return { record: null, error: 'Số tiền phải lớn hơn 0.' }
    }
    const paymentLimit = getPaymentLimit(candidate, input.method)
    if (paymentLimit <= 0 || input.amount > paymentLimit) {
      return { record: null, error: `Số tiền vượt giới hạn ${paymentLimit.toLocaleString('vi-VN')} đ cho hình thức thanh toán này.` }
    }
    const paidAt = new Date(input.paidAt)
    if (!Number.isFinite(paidAt.getTime())) return { record: null, error: 'Ngày thanh toán không hợp lệ.' }
    const now = new Date()
    if (paidAt.getTime() > now.getTime() + 5 * 60_000) {
      return { record: null, error: 'Ngày thanh toán không được quá 5 phút trong tương lai.' }
    }
    if (paidAt.getTime() < new Date(candidate.createdAt).getTime()) {
      return { record: null, error: 'Ngày thanh toán không được trước ngày lập chứng từ.' }
    }
    if (input.method === 'DEPOSIT_DEDUCT' && candidate.refType !== 'EXPORT_SLIP') {
      return { record: null, error: 'Chỉ phiếu xuất mới hỗ trợ trừ cọc.' }
    }
    if (input.method === 'BANK_TRANSFER' && !input.bankRef.trim()) {
      return { record: null, error: 'Vui lòng nhập mã tham chiếu chuyển khoản.' }
    }

    const id = Math.max(0, ...get().payments.map((payment) => payment.id)) + 1
    const record: PaymentRecord = {
      ...input,
      id,
      code: `TT-${now.getFullYear()}-${String(id).padStart(4, '0')}`,
      refCode: candidate.code,
      direction: candidate.direction,
      bankRef: input.method === 'BANK_TRANSFER' ? input.bankRef.trim() : '',
      paidAt: paidAt.toISOString(),
      note: input.note.trim(),
      createdBy: mockSessionUser.fullName,
      createdAt: now.toISOString(),
    }

    if (input.refType === 'RECEIPT') {
      useReceiptStore.setState((state) => ({
        receipts: state.receipts.map((receipt) => {
          if (receipt.id !== input.refId) return receipt
          const paidAmount = Math.max(0, receipt.paidAmount + (input.direction === 'OUT' ? input.amount : -input.amount))
          return { ...receipt, paidAmount, paymentStatus: paymentStatus(paidAmount, receipt.totalAmount) }
        }),
      }))
    } else if (input.refType === 'EXPORT_SLIP') {
      useExportStore.setState((state) => ({
        slips: state.slips.map((slip) => {
          if (slip.id !== input.refId) return slip
          const paidAmount = Math.max(0, slip.paidAmount + (input.direction === 'IN' ? input.amount : -input.amount))
          return { ...slip, paidAmount, paymentStatus: paymentStatus(paidAmount, slip.totalAmount) }
        }),
      }))
    }

    set((state) => ({ payments: [record, ...state.payments] }))
    return { record, error: null }
  },
}))

export function paymentReferenceLabel(refType: PaymentReferenceType) {
  return {
    RECEIPT: 'Phiếu nhập',
    EXPORT_SLIP: 'Phiếu xuất',
  }[refType]
}

export function paymentDirectionLabel(direction: PaymentDirection) {
  return direction === 'IN' ? 'Thu vào' : 'Chi ra'
}

export function paymentMethodLabel(method: PaymentMethod) {
  if (method === 'CASH') return 'Tiền mặt'
  if (method === 'DEPOSIT_DEDUCT') return 'Trừ cọc'
  return 'Chuyển khoản'
}
