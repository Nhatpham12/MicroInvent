import { useMemo, useState } from 'react'
import { Link } from 'react-router-dom'
import { AppShell } from '../../components/AppShell'
import { useCatalogStore } from '../catalog/catalogStore'
import type { CatalogRow } from '../catalog/catalogData'
import { useExportStore } from '../exports/exportStore'
import './WarrantiesPage.css'

type WarrantyTab = 'PRODUCTS' | 'SLIPS'

function warrantyMonths(product: CatalogRow) {
  const months = Number(product.warrantyMonths ?? 0)
  return Number.isFinite(months) && months > 0 ? months : 0
}

function formatDateTime(value: string) {
  const date = new Date(value)
  return Number.isNaN(date.getTime())
    ? '—'
    : date.toLocaleString('vi-VN', { dateStyle: 'short', timeStyle: 'short' })
}

const exportStatusLabels: Record<string, string> = {
  PENDING: 'Chờ xác nhận',
  CONFIRMED: 'Đã xác nhận',
  EXPORTED: 'Đã xuất',
  CANCELLED: 'Đã hủy',
}

function WarrantiesPage() {
  const [tab, setTab] = useState<WarrantyTab>('PRODUCTS')
  const [query, setQuery] = useState('')
  const products = useCatalogStore((state) => state.rowsByKind.products)
  const exports = useExportStore((state) => state.slips)
  const needle = query.trim().toLocaleLowerCase('vi')

  const productsWithWarranty = useMemo(() => products
    .filter((product) => warrantyMonths(product) > 0)
    .filter((product) =>
      `${product.code} ${product.name} ${product.group ?? ''}`
        .toLocaleLowerCase('vi').includes(needle),
    )
    .sort((left, right) => String(left.code).localeCompare(String(right.code))),
  [needle, products])

  const warrantySlips = useMemo(() => exports
    .filter((slip) => slip.exportType === 'WARRANTY' && slip.status !== 'CANCELLED')
    .filter((slip) => `${slip.code} ${slip.customerName} ${slip.lines.map((line) =>
      `${line.productCode} ${line.productName} ${line.serials.join(' ')}`,
    ).join(' ')}`.toLocaleLowerCase('vi').includes(needle))
    .sort((left, right) => new Date(right.createdAt).getTime() - new Date(left.createdAt).getTime()),
  [exports, needle])

  const configuredProductCount = products.filter((product) => warrantyMonths(product) > 0).length
  const activeWarrantySlips = exports.filter((slip) =>
    slip.exportType === 'WARRANTY' && slip.status !== 'CANCELLED',
  )
  const warrantySerialCount = new Set(activeWarrantySlips.flatMap((slip) =>
    slip.lines.flatMap((line) => line.serials),
  )).size

  return (
    <AppShell activePath="/warranties">
      <div className="warranties-page">
        <div className="warranties-heading">
          <div>
            <p className="warranties-breadcrumb">Trang chủ / Bảo hành</p>
            <h1>Tra cứu bảo hành</h1>
            <p className="warranties-subtitle">Tra cứu thời hạn trong danh mục và phiếu xuất bảo hành mẫu.</p>
          </div>
          <span className="warranties-sample-badge"><i /> Dữ liệu mẫu</span>
        </div>

        <section aria-label="Tổng quan bảo hành" className="warranties-summary">
          <article><span>Sản phẩm có thời hạn bảo hành</span><strong>{configuredProductCount}</strong><small>theo danh mục sản phẩm</small></article>
          <article><span>Phiếu xuất bảo hành</span><strong>{activeWarrantySlips.length}</strong><small>không bao gồm phiếu đã hủy</small></article>
          <article><span>Serial trên phiếu</span><strong>{warrantySerialCount}</strong><small>không xác nhận còn hiệu lực</small></article>
        </section>

        <section aria-label="Tra cứu danh sách bảo hành" className="warranties-card">
          <div className="warranties-toolbar">
            <div className="warranties-tabs" role="group" aria-label="Loại dữ liệu bảo hành">
              <button
                aria-pressed={tab === 'PRODUCTS'}
                className={tab === 'PRODUCTS' ? 'is-active' : ''}
                onClick={() => setTab('PRODUCTS')}
                type="button"
              >
                Thời hạn theo sản phẩm
              </button>
              <button
                aria-pressed={tab === 'SLIPS'}
                className={tab === 'SLIPS' ? 'is-active' : ''}
                onClick={() => setTab('SLIPS')}
                type="button"
              >
                Phiếu xuất bảo hành <span>{activeWarrantySlips.length}</span>
              </button>
            </div>
            <label className="warranties-search">
              <span aria-hidden="true">⌕</span>
              <input
                aria-label={tab === 'PRODUCTS' ? 'Tìm sản phẩm' : 'Tìm phiếu xuất bảo hành'}
                onChange={(event) => setQuery(event.target.value)}
                placeholder={tab === 'PRODUCTS' ? 'Tìm mã, tên sản phẩm…' : 'Tìm phiếu, sản phẩm, serial…'}
                value={query}
              />
            </label>
          </div>

          {tab === 'PRODUCTS' ? (
            <div className="warranties-table-scroll">
              <table className="warranties-table">
                <thead><tr><th>Mã sản phẩm</th><th>Tên sản phẩm</th><th>Nhóm</th><th>Thời hạn danh mục</th><th>Quản lý serial</th></tr></thead>
                <tbody>
                  {productsWithWarranty.map((product) => (
                    <tr key={product.id}>
                      <td><Link to="/catalog/products">{product.code}</Link></td>
                      <td>{product.name}</td>
                      <td>{String(product.group ?? '—')}</td>
                      <td>{warrantyMonths(product)} tháng</td>
                      <td>{product.hasSerial ? 'Có' : 'Không'}</td>
                    </tr>
                  ))}
                  {!productsWithWarranty.length && (
                    <tr><td className="warranties-empty-cell" colSpan={5}>Không tìm thấy sản phẩm có thời hạn bảo hành.</td></tr>
                  )}
                </tbody>
              </table>
            </div>
          ) : (
            <div className="warranties-table-scroll">
              <table className="warranties-table">
                <thead><tr><th>Ngày tạo</th><th>Mã phiếu</th><th>Khách hàng</th><th>Sản phẩm / serial</th><th>Kho</th><th>Trạng thái</th></tr></thead>
                <tbody>
                  {warrantySlips.map((slip) => (
                    <tr key={slip.id}>
                      <td>{formatDateTime(slip.createdAt)}</td>
                      <td><Link to={`/exports/${slip.id}`}>{slip.code}</Link></td>
                      <td>{slip.customerName || '—'}</td>
                      <td>
                        {slip.lines.map((line) => (
                          <span className="warranties-product-line" key={`${slip.id}-${line.productId}`}>
                            {line.productCode} · {line.productName}
                            {line.serials.length > 0 && <small>{line.serials.join(', ')}</small>}
                          </span>
                        ))}
                      </td>
                      <td>{slip.warehouseCode}</td>
                      <td><span className={`warranties-status warranties-status-${slip.status.toLowerCase()}`}>
                        {exportStatusLabels[slip.status] ?? slip.status}
                      </span></td>
                    </tr>
                  ))}
                  {!warrantySlips.length && (
                    <tr><td className="warranties-empty-cell" colSpan={6}>Không tìm thấy phiếu xuất bảo hành.</td></tr>
                  )}
                </tbody>
              </table>
            </div>
          )}
        </section>

        <p className="warranties-note">
          Đây là màn tra cứu mẫu, chưa phải hồ sơ yêu cầu bảo hành. Danh mục chỉ có số tháng bảo hành; dữ liệu Frontend chưa có ngày mua/hạn bảo hành cho từng serial nên không thể kết luận sản phẩm còn hạn.
        </p>
      </div>
    </AppShell>
  )
}

export default WarrantiesPage
