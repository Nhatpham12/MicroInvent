// Runtime validation coverage for stock transfer workflows.
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { authenticateMockUser, clearMockSession } from '../auth/mockAuth'
import { useExportStore, getExportAvailable } from '../exports/exportStore'
import { useHoldStore } from '../holds/holdStore'
import { useMockInventoryStore, stockAt } from '../inventory/mockInventory'
import { transferProducts, useTransferStore } from './transferStore'

const seedTransfers = useTransferStore.getState().transfers
const sessionValues = new Map<string, string>()

function futureDate() {
  const date = new Date()
  date.setDate(date.getDate() + 1)
  return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`
}

function createTransfer(productId: number, serialsSent: string[] = [], submitForApproval = false) {
  const result = useTransferStore.getState().create({
    fromWarehouseId: 1,
    toWarehouseId: 3,
    expectedDate: futureDate(),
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
    sessionValues.clear()
    vi.stubGlobal('localStorage', {
      getItem: (key: string) => sessionValues.get(key) ?? null,
      setItem: (key: string, value: string) => sessionValues.set(key, value),
      removeItem: (key: string) => sessionValues.delete(key),
    })
    authenticateMockUser('manager', '123456')
    useTransferStore.setState({ transfers: seedTransfers })
    useExportStore.setState({ slips: useExportStore.getInitialState().slips })
    useHoldStore.setState({ holds: useHoldStore.getInitialState().holds })
    useMockInventoryStore.getState().resetMovements()
  })

  afterEach(() => {
    useTransferStore.setState({ transfers: seedTransfers })
    useExportStore.setState({ slips: useExportStore.getInitialState().slips })
    useHoldStore.setState({ holds: useHoldStore.getInitialState().holds })
    useMockInventoryStore.getState().resetMovements()
    clearMockSession()
    vi.unstubAllGlobals()
  })

  it('keeps seeded line ids unique within each transfer', () => {
    for (const transfer of seedTransfers) {
      expect(new Set(transfer.lines.map((line) => line.id)).size).toBe(transfer.lines.length)
    }
  })

  it('keeps submissions pending at a zero threshold until a manager approves', () => {
    const product = transferProducts(1).find((item) => !item.hasSerial && item.available > 0)
    expect(product).toBeDefined()
    if (!product) throw new Error('Sample non-serial product is required.')

    const transfer = createTransfer(product.id, [], true)
    expect(transfer.status).toBe('PENDING')
    expect(transfer.approvedBy).toBe('')
    expect(useTransferStore.getState().approve(transfer.id)).toBeNull()
    expect(useTransferStore.getState().transfers.find((item) => item.id === transfer.id)?.approvedBy).toBe('Trần Thị Bình')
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
    expect(transfer.status).toBe('PENDING')
    expect(useTransferStore.getState().approve(transfer.id)).toBeNull()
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

  it('rejects duplicate and unknown received serials', () => {
    const product = transferProducts(1).find((item) => item.hasSerial && item.available > 0)
    expect(product).toBeDefined()
    if (!product) throw new Error('Sample serial-tracked product is required.')
    const transfer = createTransfer(product.id, ['SN-SENT'], true)
    expect(useTransferStore.getState().approve(transfer.id)).toBeNull()
    expect(useTransferStore.getState().ship(transfer.id, '')).toBeNull()

    expect(useTransferStore.getState().receive(transfer.id, [
      { lineId: transfer.lines[0].id, qtyReceived: 2, serialsReceived: ['SN-SENT', 'sn-sent'] },
    ])).toContain('không hợp lệ')
    expect(useTransferStore.getState().receive(transfer.id, [
      { lineId: transfer.lines[0].id, qtyReceived: 1, serialsReceived: ['SN-NEW'] },
    ])).toContain('không thuộc phiếu')
    expect(useTransferStore.getState().transfers.find((item) => item.id === transfer.id)?.status).toBe('IN_TRANSIT')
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
      expectedDate: futureDate(),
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
    expect(approved.status).toBe('PENDING')
    expect(useTransferStore.getState().approve(approved.id)).toBeNull()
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
      expectedDate: futureDate(),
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
      expectedDate: input.expectedDate,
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
      expectedDate: futureDate(),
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

  it('applies completed transfer quantities to the source and destination stock', () => {
    const productId = 10
    const sourceBefore = stockAt(productId, 1)
    const destinationBefore = stockAt(productId, 3)
    const transfer = createTransfer(productId, [], true)

    expect(getExportAvailable(productId, 1)).toBe(sourceBefore - 1)
    expect(useTransferStore.getState().approve(transfer.id)).toBeNull()
    expect(useTransferStore.getState().ship(transfer.id, '')).toBeNull()
    expect(useTransferStore.getState().receive(transfer.id, [
      { lineId: transfer.lines[0].id, qtyReceived: 1, serialsReceived: [], qtyDamaged: 0 },
    ])).toBeNull()
    expect(useTransferStore.getState().completeReceived(transfer.id)).toBeNull()

    expect(stockAt(productId, 1)).toBe(sourceBefore - 1)
    expect(stockAt(productId, 3)).toBe(destinationBefore + 1)
    expect(getExportAvailable(productId, 1)).toBe(sourceBefore - 1)
    expect(getExportAvailable(productId, 3)).toBe(destinationBefore + 1)
  })

  it('returns excess received quantities to the source on completion', () => {
    const productId = 10
    const sourceBefore = stockAt(productId, 1)
    const destinationBefore = stockAt(productId, 3)
    const transfer = createTransfer(productId, [], true)
    expect(useTransferStore.getState().approve(transfer.id)).toBeNull()
    expect(useTransferStore.getState().ship(transfer.id, '')).toBeNull()
    expect(useTransferStore.getState().receive(transfer.id, [
      { lineId: transfer.lines[0].id, qtyReceived: 2, serialsReceived: [], qtyDamaged: 0 },
    ])).toBeNull()
    const excess = useTransferStore.getState().transfers
      .find((item) => item.id === transfer.id)?.discrepancies[0]
    expect(excess?.type).toBe('EXCESS')
    if (!excess) throw new Error('Expected an excess discrepancy.')

    expect(useTransferStore.getState().resolveDiscrepancy(transfer.id, excess.id, 'RETURN_TO_SOURCE')).toBeNull()
    expect(useTransferStore.getState().completeDiscrepancy(transfer.id)).toBeNull()
    expect(stockAt(productId, 1)).toBe(sourceBefore - 1)
    expect(stockAt(productId, 3)).toBe(destinationBefore + 1)
  })

  it('requires a manager for manager-only transfer actions and validates discrepancy resolutions once', () => {
    const transfer = createTransfer(10, [], true)
    authenticateMockUser('storekeeper', '123456')
    expect(useTransferStore.getState().approve(transfer.id)).toContain('quản lý')
    authenticateMockUser('manager', '123456')
    expect(useTransferStore.getState().approve(transfer.id)).toBeNull()
    expect(useTransferStore.getState().ship(transfer.id, '')).toBeNull()
    expect(useTransferStore.getState().receive(transfer.id, [
      { lineId: transfer.lines[0].id, qtyReceived: 2, serialsReceived: [], qtyDamaged: 1 },
    ])).toBeNull()

    const discrepancy = useTransferStore.getState().transfers
      .find((item) => item.id === transfer.id)?.discrepancies.find((item) => item.type === 'DAMAGED')
    expect(discrepancy).toBeDefined()
    if (!discrepancy) throw new Error('Expected damaged item discrepancy.')
    expect(useTransferStore.getState().resolveDiscrepancy(transfer.id, discrepancy.id, 'RESEND')).toContain('không áp dụng')
    expect(useTransferStore.getState().resolveDiscrepancy(transfer.id, discrepancy.id, 'LOSS')).toBeNull()
    expect(useTransferStore.getState().resolveDiscrepancy(transfer.id, discrepancy.id, 'RETURN_TO_SOURCE')).toContain('đã được xử lý')
  })

  it('rejects invalid expected dates and negative shipping charges at the store boundary', () => {
    const product = transferProducts(1).find((item) => !item.hasSerial && item.available > 0)
    expect(product).toBeDefined()
    if (!product) throw new Error('Sample non-serial product is required.')
    const baseInput = {
      fromWarehouseId: 1,
      toWarehouseId: 3,
      expectedDate: '2000-01-01',
      shippingMethod: 'INTERNAL' as const,
      trackingNo: '',
      shippingCost: 0,
      reason: 'Bổ sung hàng',
      note: '',
      submitForApproval: false,
      lines: [{ productId: product.id, qtySent: 1, serialsSent: [] }],
    }

    expect(useTransferStore.getState().create(baseInput).error).toContain('không được trước hôm nay')
    expect(useTransferStore.getState().create({ ...baseInput, expectedDate: '', shippingCost: -1 }).error).toContain('không âm')
  })
})
