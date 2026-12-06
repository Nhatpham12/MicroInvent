// Runtime validation coverage for stock transfer workflows.
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { transferProducts, useTransferStore } from './transferStore'

const seedTransfers = useTransferStore.getState().transfers

function createTransfer(productId: number, serialsSent: string[] = [], submitForApproval = false) {
  const result = useTransferStore.getState().create({
    fromWarehouseId: 1,
    toWarehouseId: 3,
    expectedDate: '2026-12-02',
    shippingMethod: 'INTERNAL',
    trackingNo: '',
    shippingCost: 0,
    reason: 'Bổ sung hàng cho kho nhận',
    note: '',
    submitForApproval,
    lines: [{ productId, qtySent: serialsSent.length || 1, serialsSent }],
  })
  expect(result.error).toBeNull()
  if (!result.record) throw new Error(result.error ?? 'Transfer creation failed.')
  return result.record
}

describe('stock transfer workflow', () => {
  beforeEach(() => {
    useTransferStore.setState({ transfers: seedTransfers })
  })

  afterEach(() => {
    useTransferStore.setState({ transfers: seedTransfers })
  })

  it('keeps seeded line ids unique within each transfer', () => {
    for (const transfer of seedTransfers) {
      expect(new Set(transfer.lines.map((line) => line.id)).size).toBe(transfer.lines.length)
    }
  })

  it('auto-approves submitted transfers at a zero approval threshold', () => {
    const product = transferProducts(1).find((item) => !item.hasSerial && item.available > 0)
    expect(product).toBeDefined()
    if (!product) throw new Error('Sample non-serial product is required.')

    const transfer = createTransfer(product.id, [], true)
    expect(transfer.status).toBe('APPROVED')
    expect(useTransferStore.getState().ship(transfer.id, '')).toBeNull()
    expect(useTransferStore.getState().receive(transfer.id, [
      { lineId: transfer.lines[0].id, qtyReceived: 1, serialsReceived: [], qtyDamaged: 0 },
    ])).toBeNull()
    expect(useTransferStore.getState().transfers.find((item) => item.id === transfer.id)?.status).toBe('RECEIVED')
    expect(useTransferStore.getState().completeReceived(transfer.id)).toBeNull()
    expect(useTransferStore.getState().transfers.find((item) => item.id === transfer.id)?.status).toBe('COMPLETED')
  })

  it('requires each missing item discrepancy to be resolved before completion', () => {
    const product = transferProducts(1).find((item) => item.hasSerial && item.available >= 2)
    expect(product).toBeDefined()
    if (!product) throw new Error('Sample serial-tracked product is required.')

    const transfer = createTransfer(product.id, ['SN-TEST-01', 'SN-TEST-02'], true)
    expect(useTransferStore.getState().ship(transfer.id, '')).toBeNull()
    expect(useTransferStore.getState().receive(transfer.id, [
      { lineId: transfer.lines[0].id, qtyReceived: 1, serialsReceived: ['SN-TEST-01'] },
    ])).toBeNull()
    const saved = useTransferStore.getState().transfers.find((item) => item.id === transfer.id)
    expect(saved?.status).toBe('DISCREPANCY')
    expect(saved?.discrepancies).toMatchObject([
      { type: 'MISSING', qty: 1, serials: ['SN-TEST-02'], resolution: null },
    ])
    expect(useTransferStore.getState().completeDiscrepancy(transfer.id)).toContain('từng dòng sai lệch')
    const discrepancy = saved?.discrepancies[0]
    if (!discrepancy) throw new Error('Expected discrepancy record.')
    expect(useTransferStore.getState().resolveDiscrepancy(transfer.id, discrepancy.id, 'LOSS')).toBeNull()
    expect(useTransferStore.getState().completeDiscrepancy(transfer.id)).toBeNull()
  })

  it('rejects duplicate received serials and records unknown received serials as excess', () => {
    const product = transferProducts(1).find((item) => item.hasSerial && item.available > 0)
    expect(product).toBeDefined()
    if (!product) throw new Error('Sample serial-tracked product is required.')
    const transfer = createTransfer(product.id, ['SN-SENT'], true)
    expect(useTransferStore.getState().ship(transfer.id, '')).toBeNull()

    expect(useTransferStore.getState().receive(transfer.id, [
      { lineId: transfer.lines[0].id, qtyReceived: 2, serialsReceived: ['SN-NEW', 'sn-new'] },
    ])).toContain('không hợp lệ')
    expect(useTransferStore.getState().receive(transfer.id, [
      { lineId: transfer.lines[0].id, qtyReceived: 1, serialsReceived: ['SN-NEW'] },
    ])).toBeNull()
    const saved = useTransferStore.getState().transfers.find((item) => item.id === transfer.id)
    expect(saved?.discrepancies).toEqual(expect.arrayContaining([
      expect.objectContaining({ type: 'MISSING', serials: ['SN-SENT'] }),
      expect.objectContaining({ type: 'EXCESS', serials: ['SN-NEW'] }),
    ]))
  })

  it('requires a rejection reason and returns a pending transfer to draft', () => {
    const transfer = seedTransfers.find((item) => item.status === 'PENDING')
    expect(transfer).toBeDefined()
    if (!transfer) throw new Error('Pending sample transfer is required.')
    expect(useTransferStore.getState().reject(transfer.id, '  ')).toContain('lý do')
    expect(useTransferStore.getState().reject(transfer.id, 'Thiếu chứng từ')).toBeNull()
    expect(useTransferStore.getState().transfers.find((item) => item.id === transfer.id)).toMatchObject({
      status: 'DRAFT',
      rejectReason: 'Thiếu chứng từ',
    })
  })

  it('blocks transfers involving a stocktake-locked warehouse and allows cancelling approved slips', () => {
    const product = transferProducts(1)[0]
    const lockedResult = useTransferStore.getState().create({
      fromWarehouseId: 1,
      toWarehouseId: 2,
      expectedDate: '2026-12-02',
      shippingMethod: 'INTERNAL',
      trackingNo: '',
      shippingCost: 0,
      reason: 'Bổ sung hàng cho kho nhận',
      note: '',
      submitForApproval: false,
      lines: [{ productId: product.id, qtySent: 1, serialsSent: product.hasSerial ? ['SN-LOCKED'] : [] }],
    })
    expect(lockedResult.error).toContain('đang khóa')

    const availableProduct = transferProducts(1).find((item) => item.available > 0)
    expect(availableProduct).toBeDefined()
    if (!availableProduct) throw new Error('Sample available product is required.')
    const approved = createTransfer(
      availableProduct.id,
      availableProduct.hasSerial ? ['SN-CANCEL'] : [],
      true,
    )
    expect(approved.status).toBe('APPROVED')
    expect(useTransferStore.getState().cancel(approved.id)).toBeNull()
    expect(useTransferStore.getState().transfers.find((item) => item.id === approved.id)?.status).toBe('CANCELLED')
  })

  it('allows edits only while a transfer is a draft', () => {
    const product = transferProducts(1).find((item) => !item.hasSerial && item.available > 0)
    expect(product).toBeDefined()
    if (!product) throw new Error('Sample non-serial product is required.')
    const transfer = createTransfer(product.id)
    const input = {
      fromWarehouseId: 1,
      toWarehouseId: 3,
      expectedDate: '2026-12-10',
      shippingMethod: 'INTERNAL' as const,
      trackingNo: '',
      shippingCost: 0,
      reason: 'Cập nhật nhu cầu',
      note: '',
      submitForApproval: false,
      lines: [{ productId: product.id, qtySent: 1, serialsSent: [] }],
    }

    expect(useTransferStore.getState().update(transfer.id, input)).toBeNull()
    expect(useTransferStore.getState().transfers.find((item) => item.id === transfer.id)).toMatchObject({
      status: 'DRAFT',
      expectedDate: '2026-12-10',
      reason: 'Cập nhật nhu cầu',
    })
    expect(useTransferStore.getState().submit(transfer.id)).toBeNull()
    expect(useTransferStore.getState().update(transfer.id, input)).toContain('phiếu nháp')
  })

  it('creates distinct line ids for different products', () => {
    const products = transferProducts(1).filter((item) => !item.hasSerial && item.available > 0).slice(0, 2)
    expect(products).toHaveLength(2)
    if (products.length !== 2) throw new Error('Two non-serial products are required.')
    const result = useTransferStore.getState().create({
      fromWarehouseId: 1,
      toWarehouseId: 3,
      expectedDate: '2026-12-02',
      shippingMethod: 'INTERNAL',
      trackingNo: '',
      shippingCost: 0,
      reason: 'Bổ sung hàng cho kho nhận',
      note: '',
      submitForApproval: false,
      lines: products.map((product) => ({ productId: product.id, qtySent: 1, serialsSent: [] })),
    })
    expect(result.error).toBeNull()
    expect(new Set(result.record?.lines.map((line) => line.id)).size).toBe(2)
  })
})
