import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { useExportStore } from '../exports/exportStore'
import { useReceiptStore } from '../receipts/receiptStore'
import { useRentalStore } from '../rentals/rentalStore'
import { useSalesReturnStore } from '../sales-returns/salesReturnStore'
import { getPaymentCandidates, usePaymentStore } from './paymentStore'

describe('payments', () => {
  let initialReceipts: ReturnType<typeof useReceiptStore.getState>['receipts']
  let initialExports: ReturnType<typeof useExportStore.getState>['slips']
  let initialRentals: ReturnType<typeof useRentalStore.getState>['contracts']
  let initialReturns: ReturnType<typeof useSalesReturnStore.getState>['returns']

  beforeEach(() => {
    initialReceipts = useReceiptStore.getState().receipts
    initialExports = useExportStore.getState().slips
    initialRentals = useRentalStore.getState().contracts
    initialReturns = useSalesReturnStore.getState().returns
    usePaymentStore.setState({ payments: [] })
  })

  afterEach(() => {
    useReceiptStore.setState({ receipts: initialReceipts })
    useExportStore.setState({ slips: initialExports })
    useRentalStore.setState({ contracts: initialRentals })
    useSalesReturnStore.setState({ returns: initialReturns })
    usePaymentStore.setState({ payments: [] })
  })

  it('records a partial supplier payment and updates the receipt balance', () => {
    const result = usePaymentStore.getState().create({
      refType: 'RECEIPT',
      refId: 2,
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
      amount: 2_000_000,
      method: 'CASH',
      bankRef: '',
      paidAt: '2026-12-01T10:00',
      note: '',
    })
    expect(result.record).toBeNull()
    expect(result.error).toContain('vượt số dư')
    expect(useReceiptStore.getState().receipts.find((item) => item.id === 2)?.paidAmount).toBe(1_000_000)
  })

  it('prevents recording refunds beyond the completed return amount', () => {
    const candidate = getPaymentCandidates(
      useReceiptStore.getState().receipts,
      useExportStore.getState().slips,
      useRentalStore.getState().contracts,
      useSalesReturnStore.getState().returns,
      [],
    ).find((item) => item.refType === 'SALES_RETURN' && item.refId === 1)
    expect(candidate?.outstanding).toBe(240_000)

    const result = usePaymentStore.getState().create({
      refType: 'SALES_RETURN',
      refId: 1,
      amount: 240_001,
      method: 'CASH',
      bankRef: '',
      paidAt: '2026-12-01T10:00',
      note: '',
    })
    expect(result.record).toBeNull()
    expect(result.error).toContain('vượt số dư')
  })
})
