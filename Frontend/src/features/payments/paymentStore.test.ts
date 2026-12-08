import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { mockSessionUser } from '../auth/mockSession'
import { useExportStore } from '../exports/exportStore'
import { useReceiptStore } from '../receipts/receiptStore'
import { getPaymentCandidates, getPaymentLimit, getPaymentSummary, usePaymentStore } from './paymentStore'
import type { PaymentRecord } from './paymentStore'

function makePayment(
  id: number,
  refId: number,
  direction: PaymentRecord['direction'],
  amount: number,
  method: PaymentRecord['method'],
): PaymentRecord {
  return {
    id,
    code: `TT-2026-${String(id).padStart(4, '0')}`,
    refType: 'EXPORT_SLIP',
    refId,
    refCode: `PXK-2026-${String(refId).padStart(4, '0')}`,
    direction,
    amount,
    method,
    bankRef: '',
    paidAt: '2026-11-18T10:00:00.000Z',
    note: '',
    createdBy: 'Tester',
    createdAt: '2026-11-18T10:00:00.000Z',
  }
}

describe('payments', () => {
  let initialReceipts: ReturnType<typeof useReceiptStore.getState>['receipts']
  let initialExports: ReturnType<typeof useExportStore.getState>['slips']
  let initialRoles: string[]

  beforeEach(() => {
    initialReceipts = useReceiptStore.getState().receipts
    initialExports = useExportStore.getState().slips
    initialRoles = [...mockSessionUser.roles]
    usePaymentStore.setState({ payments: [] })
  })

  afterEach(() => {
    useReceiptStore.setState({ receipts: initialReceipts })
    useExportStore.setState({ slips: initialExports })
    mockSessionUser.roles = initialRoles
    usePaymentStore.setState({ payments: [] })
  })

  it('records a partial supplier payment and updates the receipt balance', () => {
    const result = usePaymentStore.getState().create({
      refType: 'RECEIPT',
      refId: 2,
      direction: 'OUT',
      amount: 200_000,
      method: 'BANK_TRANSFER',
      bankRef: 'UNC-2026-200',
      paidAt: '2026-12-01T10:00',
      note: '',
    })
    expect(result.error).toBeNull()
    expect(result.record?.direction).toBe('OUT')
    const receipt = useReceiptStore.getState().receipts.find((item) => item.id === 2)
    expect(receipt?.paidAmount).toBe(1_200_000)
    expect(receipt?.paymentStatus).toBe('PARTIAL')
  })

  it('rejects a payment larger than the current outstanding balance', () => {
    const result = usePaymentStore.getState().create({
      refType: 'RECEIPT',
      refId: 2,
      direction: 'OUT',
      amount: 2_000_000,
      method: 'CASH',
      bankRef: '',
      paidAt: '2026-12-01T10:00',
      note: '',
    })
    expect(result.record).toBeNull()
    expect(result.error).toContain('vượt giới hạn')
    expect(useReceiptStore.getState().receipts.find((item) => item.id === 2)?.paidAmount).toBe(1_000_000)
  })

  it('only offers confirmed supplier receipts and sale exports for payment', () => {
    const candidates = getPaymentCandidates(
      useReceiptStore.getState().receipts,
      useExportStore.getState().slips,
      [],
    )
    expect(candidates.some((item) => item.refType === 'RECEIPT' && item.refId === 2 && item.direction === 'OUT')).toBe(true)
    expect(candidates.some((item) => item.refType === 'EXPORT_SLIP' && item.refId === 1 && item.direction === 'IN')).toBe(false)
    expect(candidates.some((item) => item.refType === 'EXPORT_SLIP' && item.refId === 3)).toBe(false)
  })

  it('limits deposit deduction to the remaining deposit and only permits it on sale receipts', () => {
    useExportStore.setState((state) => ({
      slips: state.slips.map((slip) => slip.id === 4 ? { ...slip, paidAmount: 0 } : slip),
    }))
    const result = usePaymentStore.getState().create({
      refType: 'EXPORT_SLIP',
      refId: 4,
      direction: 'IN',
      amount: 100_000,
      method: 'DEPOSIT_DEDUCT',
      bankRef: '',
      paidAt: '2026-12-01T10:00',
      note: '',
    })
    expect(result.error).toBeNull()
    expect(result.record?.direction).toBe('IN')
    expect(useExportStore.getState().slips.find((slip) => slip.id === 4)?.paidAmount).toBe(100_000)

    const overDeposit = usePaymentStore.getState().create({
      refType: 'EXPORT_SLIP',
      refId: 4,
      direction: 'IN',
      amount: 1,
      method: 'DEPOSIT_DEDUCT',
      bankRef: '',
      paidAt: '2026-12-01T10:00',
      note: '',
    })
    expect(overDeposit.record).toBeNull()
    expect(overDeposit.error).toContain('giới hạn 0')
  })

  it('allows a refund for a cancelled sale only up to the amount previously received', () => {
    useExportStore.setState((state) => ({
      slips: state.slips.map((slip) => slip.id === 5
        ? { ...slip, exportType: 'SALE', paidAmount: 75_000 }
        : slip),
    }))
    const received: PaymentRecord = {
      id: 1,
      code: 'TT-2026-0001',
      refType: 'EXPORT_SLIP',
      refId: 5,
      refCode: 'PXK-2026-0005',
      direction: 'IN',
      amount: 75_000,
      method: 'CASH',
      bankRef: '',
      paidAt: '2026-12-01T10:00:00.000Z',
      note: '',
      createdBy: 'Tester',
      createdAt: '2026-12-01T10:00:00.000Z',
    }
    usePaymentStore.setState({ payments: [received] })

    const candidate = getPaymentCandidates(
      useReceiptStore.getState().receipts,
      useExportStore.getState().slips,
      [received],
    ).find((item) => item.refType === 'EXPORT_SLIP' && item.refId === 5 && item.direction === 'OUT')
    expect(candidate?.outstanding).toBe(75_000)
  })

  it('does not offer refunds for pending exports', () => {
    const receipt = makePayment(1, 2, 'IN', 500_000, 'CASH')
    usePaymentStore.setState({ payments: [receipt] })

    const candidates = getPaymentCandidates(
      useReceiptStore.getState().receipts,
      useExportStore.getState().slips,
      [receipt],
    )
    expect(candidates.some((item) =>
      item.refType === 'EXPORT_SLIP' && item.refId === 2 && item.direction === 'OUT',
    )).toBe(false)
  })

  it('tracks cash refunds separately from deposit use and supports refunds to the deposit', () => {
    const payments: PaymentRecord[] = [
      makePayment(1, 4, 'IN', 100_000, 'DEPOSIT_DEDUCT'),
      makePayment(2, 4, 'IN', 20_000, 'CASH'),
      makePayment(3, 4, 'OUT', 10_000, 'CASH'),
      makePayment(4, 4, 'OUT', 25_000, 'DEPOSIT_DEDUCT'),
    ]
    useExportStore.setState((state) => ({
      slips: state.slips.map((slip) => slip.id === 4 ? { ...slip, paidAmount: 85_000 } : slip),
    }))

    const candidates = getPaymentCandidates(
      useReceiptStore.getState().receipts,
      useExportStore.getState().slips,
      payments,
    )
    const debt = candidates.find((item) => item.refId === 4 && item.direction === 'IN')
    const refund = candidates.find((item) => item.refId === 4 && item.direction === 'OUT')
    expect(debt?.depositAvailable).toBe(25_000)
    expect(refund?.depositUsed).toBe(75_000)
    expect(refund?.cashRefundAvailable).toBe(10_000)
    if (!debt) throw new Error('Expected a payment candidate.')
    if (!refund) throw new Error('Expected a refund candidate.')
    expect(getPaymentLimit(debt, 'DEPOSIT_DEDUCT')).toBe(25_000)
    expect(getPaymentLimit(refund, 'CASH')).toBe(10_000)
    expect(getPaymentLimit(refund, 'DEPOSIT_DEDUCT')).toBe(75_000)

    usePaymentStore.setState({ payments })
    const overCashRefund = usePaymentStore.getState().create({
      refType: 'EXPORT_SLIP',
      refId: 4,
      direction: 'OUT',
      amount: 10_001,
      method: 'CASH',
      bankRef: '',
      paidAt: '2026-12-01T10:00',
      note: '',
    })
    expect(overCashRefund.error).toContain('giới hạn 10.000')

    const depositRefund = usePaymentStore.getState().create({
      refType: 'EXPORT_SLIP',
      refId: 4,
      direction: 'OUT',
      amount: 25_000,
      method: 'DEPOSIT_DEDUCT',
      bankRef: '',
      paidAt: '2026-12-01T10:00',
      note: '',
    })
    expect(depositRefund.error).toBeNull()
    const updated = getPaymentCandidates(
      useReceiptStore.getState().receipts,
      useExportStore.getState().slips,
      usePaymentStore.getState().payments,
    ).find((item) => item.refId === 4 && item.direction === 'OUT')
    expect(updated?.depositUsed).toBe(50_000)
  })

  it('excludes refunds from debt summary totals', () => {
    const candidates = getPaymentCandidates(
      useReceiptStore.getState().receipts,
      useExportStore.getState().slips,
      [],
    )
    expect(getPaymentSummary(candidates, '2026-12-01')).toEqual({
      receivables: 0,
      payables: 1_592_000,
      overdue: 0,
    })
  })

  it('requires receipt payment roles for supplier refunds, including cancelled receipts', () => {
    mockSessionUser.roles = ['STOREKEEPER']
    useReceiptStore.setState((state) => ({
      receipts: state.receipts.map((receipt) => receipt.id === 2
        ? { ...receipt, status: 'CANCELLED', paidAmount: 300_000 }
        : receipt),
    }))
    const candidate = getPaymentCandidates(
      useReceiptStore.getState().receipts,
      useExportStore.getState().slips,
      [],
    ).find((item) => item.refType === 'RECEIPT' && item.refId === 2 && item.direction === 'IN')
    expect(candidate?.actionable).toBe(false)
    expect(candidate?.actionNote).toContain('quản trị viên')
  })

  it('rejects payment dates before the document or more than five minutes ahead', () => {
    const tooEarly = usePaymentStore.getState().create({
      refType: 'RECEIPT',
      refId: 2,
      direction: 'OUT',
      amount: 1,
      method: 'CASH',
      bankRef: '',
      paidAt: '2026-11-16T00:00',
      note: '',
    })
    expect(tooEarly.error).toContain('trước ngày lập chứng từ')

    const sameDayEarlierTime = usePaymentStore.getState().create({
      refType: 'RECEIPT',
      refId: 2,
      direction: 'OUT',
      amount: 1,
      method: 'CASH',
      bankRef: '',
      paidAt: '2026-11-17T08:00',
      note: '',
    })
    expect(sameDayEarlierTime.error).toBeNull()

    const beforeSupportedYear = usePaymentStore.getState().create({
      refType: 'RECEIPT',
      refId: 2,
      direction: 'OUT',
      amount: 1,
      method: 'CASH',
      bankRef: '',
      paidAt: '1999-11-17T15:00',
      note: '',
    })
    expect(beforeSupportedYear.error).toContain('từ 2000')

    const futureDate = new Date(Date.now() + 6 * 60_000)
    futureDate.setMinutes(futureDate.getMinutes() - futureDate.getTimezoneOffset())
    const future = futureDate.toISOString().slice(0, 16)
    const tooLate = usePaymentStore.getState().create({
      refType: 'RECEIPT',
      refId: 2,
      direction: 'OUT',
      amount: 1,
      method: 'CASH',
      bankRef: '',
      paidAt: future,
      note: '',
    })
    expect(tooLate.error).toContain('quá 5 phút')
  })
})
