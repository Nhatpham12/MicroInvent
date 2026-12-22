import { describe, expect, it } from 'vitest'
import { serializeCatalogRows } from './catalogData'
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
