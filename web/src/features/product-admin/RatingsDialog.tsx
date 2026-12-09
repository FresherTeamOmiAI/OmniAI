import { useEffect, useRef, useState } from 'react'
import { formatVnDateTime } from '../../shared/lib/format'
import { ApiError } from '../../shared/lib/http'
import type { Product, SalesChannel } from '../../shared/types'
import { listRatings, type ProductRatings } from './api'

interface Props {
  token: string
  product: Product
  /** Kênh lọc được: chỉ kênh sàn (shop không có đánh giá trên web store). */
  channels: SalesChannel[]
  onClose: () => void
  onUnauthorized: () => void
}

const AVERAGE = new Intl.NumberFormat('vi-VN', { minimumFractionDigits: 1, maximumFractionDigits: 2 })

function Stars({ value }: { value: number }) {
  return (
    <span className="stars" role="img" aria-label={`${value} trên 5 sao`}>
      {'★'.repeat(value)}<span className="stars-off">{'★'.repeat(5 - value)}</span>
    </span>
  )
}

// Đánh giá của khách trên sàn cho 1 sản phẩm (US-55, T-55.4). Hub đọc từ sàn 5 phút/lần (T-55.3); chỉ xem, không trả lời.
export function RatingsDialog({ token, product, channels, onClose, onUnauthorized }: Props) {
  const dialogRef = useRef<HTMLDialogElement>(null)
  const [channel, setChannel] = useState('')
  const [page, setPage] = useState(0)
  const [result, setResult] = useState<{ key: string; data: ProductRatings | null; error: string | null } | null>(null)
  const [opener] = useState(() => (document.activeElement instanceof HTMLElement ? document.activeElement : null))

  const key = `${channel}#${page}`
  const loading = result?.key !== key
  const data = result?.data ?? null

  useEffect(() => {
    const dialog = dialogRef.current
    if (dialog && !dialog.open) dialog.showModal()
    return () => {
      if (opener?.isConnected) opener.focus()
    }
  }, [opener])

  useEffect(() => {
    let current = true
    listRatings(token, product.id, channel, page)
      .then((d) => current && setResult({ key, data: d, error: null }))
      .catch((e) => {
        if (!current) return
        if (e instanceof ApiError && e.status === 401) return onUnauthorized()
        setResult((r) => ({ key, data: r?.data ?? null, error: (e as Error).message }))
      })
    return () => {
      current = false
    }
  }, [token, product.id, channel, page, key, onUnauthorized])

  const channelName = (code: string) => channels.find((c) => c.code === code)?.name ?? code
  const ratings = data?.ratings
  const totalPages = ratings ? Math.max(1, Math.ceil(ratings.total / ratings.size)) : 1
  const summaryOf = (code: string) => data?.summary.find((s) => s.channel === code)

  return (
    <dialog ref={dialogRef} className="product-dialog" onClose={onClose} aria-labelledby="rt-title">
      <div className="price-history">
        <header className="dialog-header">
          <h2 id="rt-title">Đánh giá · {product.sku}</h2>
          <button type="button" className="btn-icon" onClick={onClose} aria-label="Đóng">×</button>
        </header>
        <div className="dialog-body">
          <p className="muted">{product.name}. Đánh giá của khách trên sàn, hub đọc 5 phút một lần, mới nhất trước. Giờ Việt Nam.</p>
          {data && (
            <ul className="rating-summary" aria-label="Điểm trung bình theo kênh">
              {channels.map((c) => {
                const s = summaryOf(c.code)
                return (
                  <li key={c.code}>
                    <span className="rating-summary-channel">{c.name}</span>
                    {s && s.count > 0
                      ? <><strong>{AVERAGE.format(s.average)} <span className="stars" aria-hidden="true">★</span></strong><span className="muted">{s.count} đánh giá</span></>
                      : <span className="muted">Chưa có đánh giá</span>}
                  </li>
                )
              })}
            </ul>
          )}
          <div className="ph-chips" role="group" aria-label="Lọc theo kênh">
            {[{ code: '', name: 'Mọi kênh' }, ...channels].map((c) => (
              <button key={c.code} type="button" className={channel === c.code ? 'chip chip-active' : 'chip'}
                aria-pressed={channel === c.code} onClick={() => { setChannel(c.code); setPage(0) }}>{c.name}</button>
            ))}
          </div>
          {result?.error && <p className="error" role="alert">{result.error}</p>}
          <div className="table-wrap">
            <table className={loading && data ? 'is-loading' : undefined} aria-busy={loading}>
              <thead>
                <tr>
                  <th>Thời điểm</th>
                  <th>Kênh</th>
                  <th>Điểm</th>
                  <th>Nội dung</th>
                  <th>Người mua</th>
                  <th>Mã đơn</th>
                </tr>
              </thead>
              <tbody>
                {ratings?.items.length === 0 && <tr><td colSpan={6} className="muted">Chưa có đánh giá nào.</td></tr>}
                {ratings?.items.map((r) => (
                  <tr key={r.id}>
                    <td className="ph-time">{formatVnDateTime(r.channelCreatedAt)}</td>
                    <td>{channelName(r.channel)}</td>
                    <td><Stars value={r.rating} /></td>
                    <td className="rating-content">{r.content ?? <span className="muted">Không có nội dung</span>}</td>
                    <td>{r.buyerName ?? <span className="muted">—</span>}</td>
                    <td>{r.externalOrderId ? <code>{r.externalOrderId}</code> : <span className="muted">—</span>}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          {ratings && totalPages > 1 && (
            <nav className="pager" aria-label="Phân trang đánh giá">
              <button type="button" className="btn btn-sm" disabled={page === 0} onClick={() => setPage(page - 1)}>‹ Mới hơn</button>
              <span>Trang {page + 1}/{totalPages}</span>
              <button type="button" className="btn btn-sm" disabled={page + 1 >= totalPages} onClick={() => setPage(page + 1)}>Cũ hơn ›</button>
            </nav>
          )}
        </div>
        <footer className="dialog-footer">
          <button type="button" className="btn" onClick={onClose}>Đóng</button>
        </footer>
      </div>
    </dialog>
  )
}
