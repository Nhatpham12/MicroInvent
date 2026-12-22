import { useMemo, useState } from 'react'
import type { FormEvent } from 'react'
import { AppShell } from '../../components/AppShell'
import { useExportStore } from '../exports/exportStore'
import { useReceiptStore } from '../receipts/receiptStore'
import {
  getPaymentCandidates,
  getPaymentLimit,
  paymentDirectionLabel,
  paymentMethodLabel,
  paymentReferenceLabel,
  usePaymentStore,
} from './paymentStore'
import type { PaymentCandidate, PaymentDirection, PaymentMethod, PaymentReferenceType } from './paymentStore'
import './PaymentsPage.css'

type PaymentTab = 'DEBTS' | 'HISTORY'

const money = (amount: number) => `${amount.toLocaleString('vi-VN')} đ`
const localInputDateTime = (value = new Date()) => {
  const date = value
  const adjusted = new Date(date.getTime() - date.getTimezoneOffset() * 60_000)
  return adjusted.toISOString().slice(0, 16)
}
const localDateString = () => {
  const date = new Date()
  const adjusted = new Date(date.getTime() - date.getTimezoneOffset() * 60_000)
  return adjusted.toISOString().slice(0, 10)
}
const dateTimeLabel = (value: string) => {
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? '—' : date.toLocaleString('vi-VN', { dateStyle: 'short', timeStyle: 'short' })
}
const dateLabel = (value: string | null) => {
  if (!value) return '—'
  const date = new Date(`${value}T00:00:00`)
  return Number.isNaN(date.getTime()) ? '—' : date.toLocaleDateString('vi-VN')
}

function PaymentsPage() {
  const receipts = useReceiptStore((state) => state.receipts)
  const exports = useExportStore((state) => state.slips)
  const payments = usePaymentStore((state) => state.payments)
  const create = usePaymentStore((state) => state.create)
  const [tab, setTab] = useState<PaymentTab>('DEBTS')
  const [query, setQuery] = useState('')
  const [directionFilter, setDirectionFilter] = useState<PaymentDirection | ''>('')
  const [selected, setSelected] = useState<PaymentCandidate | null>(null)
  const [amount, setAmount] = useState('')
  const [method, setMethod] = useState<PaymentMethod>('BANK_TRANSFER')
  const [bankRef, setBankRef] = useState('')
  const [paidAt, setPaidAt] = useState(localInputDateTime)
  const [maxPaidAt] = useState(() => localInputDateTime(new Date(Date.now() + 5 * 60_000)))
  const [note, setNote] = useState('')
  const [formError, setFormError] = useState('')
  const [feedback, setFeedback] = useState('')

  const candidates = useMemo(
    () => getPaymentCandidates(receipts, exports, payments),
    [exports, payments, receipts],
  )
  const debts = useMemo(() => {
    const needle = query.trim().toLocaleLowerCase('vi')
    return candidates.filter((candidate) =>
      (!directionFilter || candidate.direction === directionFilter) &&
      `${candidate.code} ${candidate.counterparty} ${paymentReferenceLabel(candidate.refType)}`
        .toLocaleLowerCase('vi').includes(needle),
    )
  }, [candidates, directionFilter, query])
  const history = useMemo(() => {
    const needle = query.trim().toLocaleLowerCase('vi')
    return payments.filter((payment) =>
      (!directionFilter || payment.direction === directionFilter) &&
      `${payment.code} ${payment.refCode} ${payment.note} ${payment.bankRef} ${payment.createdBy}`
        .toLocaleLowerCase('vi').includes(needle),
    )
  }, [directionFilter, payments, query])

  const actionable = candidates.filter((candidate) => candidate.actionable)
  const receivables = actionable.filter((candidate) => candidate.direction === 'IN')
    .reduce((sum, candidate) => sum + candidate.outstanding, 0)
  const payables = actionable.filter((candidate) => candidate.direction === 'OUT')
    .reduce((sum, candidate) => sum + candidate.outstanding, 0)
  const overdue = actionable.filter((candidate) => candidate.dueDate && candidate.dueDate < localDateString())
    .reduce((sum, candidate) => sum + candidate.outstanding, 0)
  function openPayment(candidate: PaymentCandidate) {
    setSelected(candidate)
    setAmount(String(getPaymentLimit(candidate, 'BANK_TRANSFER')))
    setMethod('BANK_TRANSFER')
    setBankRef('')
    setPaidAt(localInputDateTime(new Date(Math.max(Date.now(), new Date(candidate.createdAt).getTime()))))
    setNote('')
    setFormError('')
  }

  function submitPayment(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!selected) return
    setFormError('')
    const result = create({
      refType: selected.refType,
      refId: selected.refId,
      direction: selected.direction,
      amount: Number(amount),
      method,
      bankRef,
      paidAt,
      note,
    })
    if (result.error || !result.record) {
      setFormError(result.error ?? 'Không thể ghi nhận giao dịch.')
      return
    }
    setSelected(null)
    setTab('HISTORY')
    setFeedback(`Đã ghi nhận ${money(result.record.amount)} cho ${result.record.refCode}.`)
  }

  const directionOptions: [PaymentDirection | '', string][] = [
    ['', 'Thu và chi'],
    ['IN', 'Thu vào'],
    ['OUT', 'Chi ra'],
  ]

  return (
    <AppShell activePath="/payments">
      <div className="payments-page">
        <div className="payments-title-row">
          <div>
            <p className="payments-breadcrumb">Trang chủ / Tài chính / Thanh toán &amp; công nợ</p>
            <h1>Thanh toán &amp; công nợ</h1>
          </div>
          <span className="payments-sample-label">Dữ liệu mẫu · chưa nối API</span>
        </div>

        <div className="payments-summary-grid">
          <article><span>Phải thu</span><strong>{money(receivables)}</strong><small>Phiếu xuất còn số dư</small></article>
          <article><span>Phải trả</span><strong>{money(payables)}</strong><small>Phiếu nhập và hoàn tiền</small></article>
          <article><span>Quá hạn</span><strong>{money(overdue)}</strong><small>Chỉ tính chứng từ có hạn thanh toán</small></article>
          <article><span>Trừ cọc khả dụng</span><strong>{money(candidates.filter((candidate) => candidate.refType === 'EXPORT_SLIP' && candidate.direction === 'IN').reduce((sum, candidate) => sum + candidate.depositAvailable, 0))}</strong><small>Chỉ áp dụng cho phiếu xuất</small></article>
        </div>

        <section aria-label="Bộ lọc thanh toán" className="payments-filter-card">
          <label className="payments-search">
            <span aria-hidden="true">⌕</span>
            <input
              aria-label="Tìm giao dịch hoặc chứng từ"
              onChange={(event) => setQuery(event.target.value)}
              placeholder="Tìm mã chứng từ, khách hàng, mã giao dịch…"
              value={query}
            />
          </label>
          <select aria-label="Lọc chiều giao dịch" onChange={(event) => setDirectionFilter(event.target.value as PaymentDirection | '')} value={directionFilter}>
            {directionOptions.map(([value, label]) => <option key={value || 'all'} value={value}>{label}</option>)}
          </select>
          <button className="payments-button payments-button-secondary" onClick={() => {
            setQuery('')
            setDirectionFilter('')
          }} type="button">Xóa lọc</button>
        </section>

        <section className="payments-card">
          <div aria-label="Nội dung tài chính" className="payments-tabs" role="tablist">
            <button aria-selected={tab === 'DEBTS'} className={tab === 'DEBTS' ? 'is-active' : ''} onClick={() => setTab('DEBTS')} role="tab" type="button">
              Công nợ <span>{candidates.length}</span>
            </button>
            <button aria-selected={tab === 'HISTORY'} className={tab === 'HISTORY' ? 'is-active' : ''} onClick={() => setTab('HISTORY')} role="tab" type="button">
              Lịch sử giao dịch <span>{payments.length}</span>
            </button>
          </div>

          {tab === 'DEBTS' ? (
            <>
              <div className="payments-table-scroll">
                <table className="payments-table">
                  <thead><tr><th>Chứng từ</th><th>Đối tác</th><th>Loại</th><th>Chiều</th><th>Tổng chứng từ</th><th>Đã thanh toán</th><th>Còn lại</th><th>Hạn</th><th /></tr></thead>
                  <tbody>
                    {debts.map((candidate) => {
                      const isOverdue = candidate.dueDate !== null && candidate.dueDate < localDateString()
                      return (
                        <tr key={`${candidate.refType}-${candidate.refId}-${candidate.direction}`}>
                          <td><strong>{candidate.code}</strong><small>{paymentReferenceLabel(candidate.refType)}</small></td>
                          <td>{candidate.counterparty}</td>
                          <td>{paymentReferenceLabel(candidate.refType)}</td>
                          <td><span className={`payments-direction direction-${candidate.direction.toLowerCase()}`}>{paymentDirectionLabel(candidate.direction)}</span></td>
                          <td>{money(candidate.totalAmount)}</td>
                          <td>{money(candidate.paidAmount)}</td>
                          <td className="payments-outstanding">{money(candidate.outstanding)}{isOverdue && <small className="payments-overdue-label">Quá hạn</small>}</td>
                          <td>{dateLabel(candidate.dueDate)}</td>
                          <td>
                            {candidate.actionable
                              ? <button className="payments-row-action" onClick={() => openPayment(candidate)} type="button">{candidate.direction === 'IN' ? 'Ghi nhận thu' : 'Ghi nhận chi'}</button>
                              : <span className="payments-review-label" title={candidate.actionNote}>Cần đối chiếu</span>}
                          </td>
                        </tr>
                      )
                    })}
                    {debts.length === 0 && <tr><td className="payments-empty" colSpan={9}>Không có khoản công nợ phù hợp.</td></tr>}
                  </tbody>
                </table>
              </div>
              <div className="payments-footer">Hiển thị {debts.length ? 1 : 0}–{debts.length} trong {debts.length} khoản</div>
            </>
          ) : (
            <>
              <div className="payments-table-scroll">
                <table className="payments-table">
                  <thead><tr><th>Mã giao dịch</th><th>Ngày thanh toán</th><th>Chứng từ</th><th>Loại</th><th>Chiều</th><th>Phương thức</th><th>Mã tham chiếu</th><th>Số tiền</th><th>Người ghi nhận</th></tr></thead>
                  <tbody>
                    {history.map((payment) => (
                      <tr key={payment.id}>
                        <td><strong>{payment.code}</strong></td>
                        <td>{dateTimeLabel(payment.paidAt)}</td>
                        <td>{payment.refCode}</td>
                        <td>{paymentReferenceLabel(payment.refType)}</td>
                        <td><span className={`payments-direction direction-${payment.direction.toLowerCase()}`}>{paymentDirectionLabel(payment.direction)}</span></td>
                        <td>{paymentMethodLabel(payment.method)}</td>
                        <td>{payment.bankRef || '—'}</td>
                        <td className="payments-outstanding">{money(payment.amount)}</td>
                        <td>{payment.createdBy}</td>
                      </tr>
                    ))}
                    {history.length === 0 && <tr><td className="payments-empty" colSpan={9}>Chưa có giao dịch chi tiết. Dữ liệu hiện có chỉ lưu tổng đã thanh toán trên chứng từ mẫu.</td></tr>}
                  </tbody>
                </table>
              </div>
              <div className="payments-footer">Hiển thị {history.length ? 1 : 0}–{history.length} trong {history.length} giao dịch</div>
            </>
          )}
        </section>

        <p className="payments-policy-note">
          Bản mẫu hỗ trợ thu/chi tiền mặt, chuyển khoản và trừ cọc cho phiếu xuất. Hoàn tiền đổi/trả bị khóa đến khi chính sách được xác nhận; đối soát ngân hàng và ghi sổ kế toán chưa được tích hợp.
        </p>

        {feedback && <div className="payments-feedback" role="status">{feedback}<button aria-label="Đóng thông báo" onClick={() => setFeedback('')} type="button">×</button></div>}

        {selected && (
          <div className="payments-modal-backdrop" onMouseDown={(event) => {
            if (event.target === event.currentTarget) setSelected(null)
          }}>
            <section aria-labelledby="payment-create-title" aria-modal="true" className="payments-modal" role="dialog">
              <header className="payments-modal-header">
                <div>
                  <p>{candidateCaption(selected.refType, selected.direction)}</p>
                  <h2 id="payment-create-title">{selected.direction === 'IN' ? 'Ghi nhận thu tiền' : 'Ghi nhận chi tiền'}</h2>
                </div>
                <button aria-label="Đóng" className="payments-close-button" onClick={() => setSelected(null)} type="button">×</button>
              </header>
              <form className="payments-form" onSubmit={submitPayment}>
                <div className="payments-document-summary">
                  <div><span>Chứng từ</span><strong>{selected.code}</strong></div>
                  <div><span>Đối tác</span><strong>{selected.counterparty}</strong></div>
                  <div><span>Số dư còn lại</span><strong>{money(selected.outstanding)}</strong></div>
                </div>
                <label>
                  <span>Số tiền <b>*</b></span>
                  <input autoFocus max={getPaymentLimit(selected, method)} min="0.01" onChange={(event) => setAmount(event.target.value)} step="0.01" type="number" value={amount} />
                </label>
                <label>
                  <span>Phương thức <b>*</b></span>
                  <select onChange={(event) => {
                    const nextMethod = event.target.value as PaymentMethod
                    const maxAmount = getPaymentLimit(selected, nextMethod)
                    setMethod(nextMethod)
                    setAmount((current) => String(Math.min(Number(current) || maxAmount, maxAmount)))
                  }} value={method}>
                    <option value="BANK_TRANSFER">Chuyển khoản</option>
                    <option value="CASH">Tiền mặt</option>
                    {selected.refType === 'EXPORT_SLIP' && selected.direction === 'IN' && selected.depositAvailable > 0 &&
                      <option value="DEPOSIT_DEDUCT">Trừ cọc</option>}
                  </select>
                </label>
                {method === 'BANK_TRANSFER' && (
                  <label>
                    <span>Mã tham chiếu chuyển khoản <b>*</b></span>
                    <input maxLength={100} onChange={(event) => setBankRef(event.target.value)} value={bankRef} />
                  </label>
                )}
                <label>
                  <span>Thời điểm thanh toán <b>*</b></span>
                  <input
                    max={maxPaidAt}
                    min={localInputDateTime(new Date(selected.createdAt))}
                    onChange={(event) => setPaidAt(event.target.value)}
                    type="datetime-local"
                    value={paidAt}
                  />
                </label>
                <label className="payments-form-full">
                  <span>Ghi chú</span>
                  <textarea maxLength={255} onChange={(event) => setNote(event.target.value)} rows={2} value={note} />
                </label>
                {formError && <p className="payments-error" role="alert">{formError}</p>}
                <footer className="payments-modal-actions">
                  <button className="payments-button payments-button-secondary" onClick={() => setSelected(null)} type="button">Hủy</button>
                  <button className="payments-button payments-button-primary" type="submit">Lưu giao dịch</button>
                </footer>
              </form>
            </section>
          </div>
        )}
      </div>
    </AppShell>
  )
}

function candidateCaption(refType: PaymentReferenceType, direction: PaymentDirection) {
  return `${paymentReferenceLabel(refType)} · ${paymentDirectionLabel(direction)}`
}

export default PaymentsPage
