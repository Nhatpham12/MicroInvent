// Runtime validation coverage for stock transfer workflows.
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { transferProducts, useTransferStore } from './transferStore'

function createTransfer(productId: number, serialsSent: string[] = []) {
  return useTransferStore.getState().create({
    fromWarehouseId: 1,
    toWarehouseId: 2,
    expectedDate: '2026-12-02',
    shippingMethod: 'INTERNAL',
    trackingNo: '',
    shippingCost: 0,
    reason: 'Bổ sung hàng cho kho nhận',
    note: '',
    submitForApproval: false,
    lines: [{ productId, qtySent: serialsSent.length || 1, serialsSent }],
  })
}

describe('stock transfer workflow', () => {
  beforeEach(() => {
    useTransferStore.setState({ transfers: [] })
  })

  afterEach(() => {
    useTransferStore.setState({ transfers: [] })
  })

  it('moves a draft through approval, shipment, receipt, and completion', () => {
    const product = transferProducts(1).find((item) => !item.hasSerial && item.available > 0)
    expect(product).toBeDefined()
    if (!product) throw new Error('Sample non-serial product is required.')

    const transfer = createTransfer(product.id)
    expect(transfer.status).toBe('DRAFT')
    expect(useTransferStore.getState().submit(transfer.id)).toBeNull()
    expect(useTransferStore.getState().approve(transfer.id)).toBeNull()
    expect(useTransferStore.getState().ship(transfer.id, '')).toBeNull()
    expect(useTransferStore.getState().receive(transfer.id, [
      { lineId: transfer.lines[0].id, qtyReceived: 1, serialsReceived: [] },
    ])).toBeNull()
    expect(useTransferStore.getState().transfers[0].status).toBe('RECEIVED')
    expect(useTransferStore.getState().completeReceived(transfer.id)).toBeNull()
    expect(useTransferStore.getState().transfers[0].status).toBe('COMPLETED')
  })

  it('marks a transfer discrepant when fewer serial-tracked units arrive', () => {
    const product = transferProducts(1).find((item) => item.hasSerial && item.available >= 2)
    expect(product).toBeDefined()
    if (!product) throw new Error('Sample serial-tracked product is required.')

    const transfer = createTransfer(product.id, ['SN-TEST-01', 'SN-TEST-02'])
    useTransferStore.getState().submit(transfer.id)
    useTransferStore.getState().approve(transfer.id)
    useTransferStore.getState().ship(transfer.id, '')

    expect(useTransferStore.getState().receive(transfer.id, [
      { lineId: transfer.lines[0].id, qtyReceived: 1, serialsReceived: ['SN-TEST-01'] },
    ])).toBeNull()
    expect(useTransferStore.getState().transfers[0].status).toBe('DISCREPANCY')
  })
})
