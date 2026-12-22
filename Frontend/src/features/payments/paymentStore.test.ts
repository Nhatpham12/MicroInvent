import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { useExportStore } from '../exports/exportStore'
import { useReceiptStore } from '../receipts/receiptStore'
import { getPaymentCandidates, usePaymentStore } from './paymentStore'
import type { PaymentRecord } from './paymentStore'

describe('payments', () => {
  let initialReceipts: ReturnType<typeof useReceiptStore.getState>['receipts']
  let initialExports: ReturnType<typeof useExportStore.getState>['slips']

  beforeEach(() => {
    initialReceipts = useReceiptStore.getState().receipts
    initialExports = useExportStore.getState().slips
    usePaymentStore.setState({ payments: [] })
  })

  afterEach(() => {
    useReceiptStore.setState({ receipts: initialReceipts })
    useExportStore.setState({ slips: initialExports })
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
