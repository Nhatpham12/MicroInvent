import { create } from 'zustand'
import { mockSessionUser } from '../auth/mockSession'
import { useExportStore } from '../exports/exportStore'
import type { ExportSlip } from '../exports/exportStore'
import { useReceiptStore } from '../receipts/receiptStore'
import type { Receipt } from '../receipts/receiptStore'
import { useRentalStore } from '../rentals/rentalStore'
import type { RentalContract } from '../rentals/rentalStore'
import { useSalesReturnStore } from '../sales-returns/salesReturnStore'
import type { SalesReturnRecord } from '../sales-returns/salesReturnStore'

export type PaymentReferenceType = 'RECEIPT' | 'EXPORT_SLIP' | 'RENTAL' | 'SALES_RETURN'
export type PaymentDirection = 'IN' | 'OUT'
export type PaymentMethod = 'CASH' | 'BANK_TRANSFER'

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
  actionable: boolean
  actionNote: string
}

export type CreatePaymentInput = {
  refType: PaymentReferenceType
  refId: number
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
  rentals: RentalContract[],
  salesReturns: SalesReturnRecord[],
  payments: PaymentRecord[],
): PaymentCandidate[] {
  const refundPaidById = new Map<number, number>()
  for (const payment of payments) {
    if (payment.refType === 'SALES_RETURN') {
      refundPaidById.set(payment.refId, (refundPaidById.get(payment.refId) ?? 0) + payment.amount)
    }
  }

  const candidates: PaymentCandidate[] = [
    ...receipts
      .filter((receipt) => receipt.status === 'CONFIRMED')
      .map((receipt) => ({
        refType: 'RECEIPT' as const,
        refId: receipt.id,
        code: receipt.code,
        direction: 'OUT' as const,
        counterparty: receipt.supplierName || receipt.customerName || 'Đối tác',
        totalAmount: receipt.totalAmount,
        paidAmount: receipt.paidAmount,
        outstanding: Math.max(0, receipt.totalAmount - receipt.paidAmount),
        dueDate: null,
        actionable: true,
        actionNote: '',
      })),
    ...exports
      .filter((slip) => slip.status !== 'CANCELLED')
      .map((slip) => ({
        refType: 'EXPORT_SLIP' as const,
        refId: slip.id,
        code: slip.code,
        direction: 'IN' as const,
        counterparty: slip.customerName || 'Khách hàng',
        totalAmount: slip.totalAmount,
        paidAmount: slip.paidAmount,
        outstanding: Math.max(0, slip.totalAmount - slip.paidAmount),
        dueDate: slip.dueDate || null,
        actionable: true,
        actionNote: '',
      })),
    ...rentals
      .filter((contract) => contract.status !== 'CANCELLED')
      .map((contract) => {
        const totalAmount = contract.depositAmount + contract.totalRent + contract.penaltyAmount
        return {
          refType: 'RENTAL' as const,
          refId: contract.id,
          code: contract.code,
          direction: 'IN' as const,
          counterparty: contract.customerName,
          totalAmount,
          paidAmount: contract.paidAmount,
          outstanding: Math.max(0, totalAmount - contract.paidAmount),
          dueDate: null,
          actionable: false,
          actionNote: 'Chờ xác nhận cách hạch toán tiền cọc và tiền thuê.',
        }
      }),
    ...salesReturns
      .filter((record) => record.status === 'COMPLETED')
      .map((record) => {
        const paidAmount = refundPaidById.get(record.id) ?? 0
        return {
          refType: 'SALES_RETURN' as const,
          refId: record.id,
          code: record.code,
          direction: 'OUT' as const,
          counterparty: 'Khách hàng đổi/trả',
          totalAmount: record.refundAmount,
          paidAmount,
          outstanding: Math.max(0, record.refundAmount - paidAmount),
          dueDate: null,
          actionable: true,
          actionNote: '',
        }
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
    useRentalStore.getState().contracts,
    useSalesReturnStore.getState().returns,
    payments,
  )
}

export const usePaymentStore = create<PaymentStore>((set, get) => ({
  payments: [],
  create: (input) => {
    const candidate = readCurrentCandidates(get().payments)
      .find((item) => item.refType === input.refType && item.refId === input.refId)
    if (!candidate) return { record: null, error: 'Không tìm thấy khoản phải thu/chi còn số dư.' }
    if (!candidate.actionable) return { record: null, error: candidate.actionNote }
    if (!Number.isFinite(input.amount) || input.amount <= 0) {
      return { record: null, error: 'Số tiền phải lớn hơn 0.' }
    }
    if (input.amount > candidate.outstanding) {
      return { record: null, error: `Số tiền vượt số dư còn lại ${candidate.outstanding.toLocaleString('vi-VN')} đ.` }
    }
    const paidAt = new Date(input.paidAt)
    if (!Number.isFinite(paidAt.getTime())) return { record: null, error: 'Ngày thanh toán không hợp lệ.' }
    if (input.method === 'BANK_TRANSFER' && !input.bankRef.trim()) {
      return { record: null, error: 'Vui lòng nhập mã tham chiếu chuyển khoản.' }
    }

    const now = new Date()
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
          const paidAmount = receipt.paidAmount + input.amount
          return { ...receipt, paidAmount, paymentStatus: paymentStatus(paidAmount, receipt.totalAmount) }
        }),
      }))
    } else if (input.refType === 'EXPORT_SLIP') {
      useExportStore.setState((state) => ({
        slips: state.slips.map((slip) => {
          if (slip.id !== input.refId) return slip
          const paidAmount = slip.paidAmount + input.amount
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
    RENTAL: 'Thuê / mượn',
    SALES_RETURN: 'Đổi / trả hàng',
  }[refType]
}

export function paymentDirectionLabel(direction: PaymentDirection) {
  return direction === 'IN' ? 'Thu vào' : 'Chi ra'
}

export function paymentMethodLabel(method: PaymentMethod) {
  return method === 'CASH' ? 'Tiền mặt' : 'Chuyển khoản'
}
