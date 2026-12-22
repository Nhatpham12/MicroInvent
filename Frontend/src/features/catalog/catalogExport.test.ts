import { describe, expect, it } from 'vitest'
import { refreshSelectedCatalogRows, serializeCatalogRows } from './catalogData'
import type { CatalogConfig, CatalogRow } from './catalogData'

describe('serializeCatalogRows', () => {
  const columns: CatalogConfig['columns'] = [
    { key: 'name', label: 'Tên', width: 120 },
    { key: 'code', label: 'Mã', width: 80 },
  ]

  it('exports selected rows as UTF-8 CSV and escapes commas, quotes, and line breaks', () => {
    const rows: CatalogRow[] = [
      { id: 1, code: 'SP-1', name: 'Sản phẩm, "đặc biệt"\nBản 2' },
    ]

    expect(serializeCatalogRows(columns, rows, (_key, value) => String(value))).toBe(
      '\uFEFF"Tên","Mã"\r\n"Sản phẩm, ""đặc biệt""\nBản 2","SP-1"',
    )
  })

  it('prefixes formula-like cell values to prevent spreadsheet formula execution', () => {
    const rows: CatalogRow[] = [
      { id: 1, code: 'SP-1', name: '=HYPERLINK("https://example.com")' },
    ]

    expect(serializeCatalogRows(columns, rows, (_key, value) => String(value))).toBe(
      '\uFEFF"Tên","Mã"\r\n"\'=HYPERLINK(""https://example.com"")","SP-1"',
    )
  })
})

describe('refreshSelectedCatalogRows', () => {
  it('replaces selected snapshots with refreshed rows while preserving selections from other pages', () => {
    const selectedRow: CatalogRow = { id: 1, code: 'SP-1', name: 'Cũ' }
    const otherPageRow: CatalogRow = { id: 2, code: 'SP-2', name: 'Trang khác' }
    const refreshedRow: CatalogRow = { id: 1, code: 'SP-1', name: 'Mới', stockAvailable: 4 }

    const refreshed = refreshSelectedCatalogRows(
      [selectedRow, otherPageRow],
      [refreshedRow],
    )

    expect(refreshed).toEqual([refreshedRow, otherPageRow])
    expect(refreshed[0]).toBe(refreshedRow)
    expect(refreshed[1]).toBe(otherPageRow)
  })

  it('keeps the existing selection array when no selected row was refreshed', () => {
    const selectedRows: CatalogRow[] = [{ id: 1, code: 'SP-1', name: 'Sản phẩm' }]

    expect(refreshSelectedCatalogRows(selectedRows, [])).toBe(selectedRows)
  })
})
