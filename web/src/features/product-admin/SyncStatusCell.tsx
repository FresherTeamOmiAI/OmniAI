import { useState } from 'react'
import { formatVnd } from '../../shared/lib/format'
import type { Product } from '../../shared/types'
import type { ReviewStatus, ReviewView, SyncAspect, SyncStatus, SyncView } from './api'

// Trạng thái đồng bộ 1 sản phẩm ra từng sàn trên bảng admin (US-49, T-49.3). Owner: LucVT.
// Ô trong bảng: mỗi kênh 1 nhãn gộp 3 phần (nội dung, giá, tồn). Bấm nhãn mở 1 hàng chi tiết rộng hết bảng
// ngay dưới sản phẩm (SyncDetail): trạng thái từng phần, giá trị đang có trên sàn, lỗi gần nhất, nút Thử lại.
// Backend không lưu giá trị đã gửi; phần SYNCED nghĩa là sàn giữ đúng giá trị hiện tại của hub (hub đổi thì dòng
// về PENDING), nên giá trị hiện ở đây lấy từ sản phẩm trên hub.
// Trạng thái duyệt của sàn (US-54, T-54.3): nhãn thứ hai cạnh nhãn đồng bộ khi sàn chưa duyệt / từ chối / khoá;
// chi tiết hiện lý do và gợi ý sửa của sàn.

const ASPECTS: { aspect: SyncAspect; label: string }[] = [
  { aspect: 'PRODUCT', label: 'Nội dung' },
  { aspect: 'PRICE', label: 'Giá' },
  { aspect: 'STOCK', label: 'Tồn kho' },
]

type Summary = SyncStatus | 'NONE'

const SUMMARY: Record<Summary, { label: string; badge: string }> = {
  FAILED: { label: 'Lỗi', badge: 'badge badge-danger' },
  PENDING: { label: 'Đang chờ', badge: 'badge badge-warn' },
  SYNCED: { label: 'Đã đồng bộ', badge: 'badge badge-on' },
  NONE: { label: 'Chưa đồng bộ', badge: 'badge badge-off' },
}

const STATUS_TEXT: Record<SyncStatus, string> = { FAILED: 'Lỗi', PENDING: 'Đang chờ gửi', SYNCED: 'Đã lên sàn' }

/** Có phần lỗi → Lỗi; còn phần chờ → Đang chờ; mọi phần đã lên → Đã đồng bộ; chưa có dòng nào → Chưa đồng bộ. */
function summarize(rows: SyncView[]): Summary {
  if (rows.length === 0) return 'NONE'
  if (rows.some((r) => r.status === 'FAILED')) return 'FAILED'
  if (rows.some((r) => r.status === 'PENDING')) return 'PENDING'
  return 'SYNCED'
}

/** Nhãn duyệt trong ô bảng. APPROVED không hiện nhãn để ô gọn, chỉ thấy trong chi tiết. */
const REVIEW: Record<ReviewStatus, { label: string; badge: string; text: string }> = {
  REVIEWING: { label: 'Đang duyệt', badge: 'badge badge-warn', text: 'Sàn đang duyệt' },
  APPROVED: { label: 'Đã duyệt', badge: 'badge badge-on', text: 'Sàn đã duyệt' },
  REJECTED: { label: 'Bị từ chối', badge: 'badge badge-danger', text: 'Sàn từ chối' },
  BANNED: { label: 'Bị khoá', badge: 'badge badge-danger', text: 'Sàn khoá vì vi phạm' },
}

const time = (iso: string | null) =>
  iso ? new Date(iso).toLocaleString('vi-VN', { hour: '2-digit', minute: '2-digit', second: '2-digit', day: '2-digit', month: '2-digit' }) : ''

export interface SyncChannel {
  code: string
  name: string
}

interface CellProps {
  productId: number
  channels: SyncChannel[]
  rows: SyncView[]
  /** Trạng thái duyệt của sản phẩm này trên các sàn (có thể rỗng). */
  reviews: ReviewView[]
  /** Mã kênh đang mở chi tiết của sản phẩm này, null nếu không mở. */
  open: string | null
  onToggle: (channel: string) => void
}

export function SyncStatusCell({ productId, channels, rows, reviews, open, onToggle }: CellProps) {
  return (
    <div className="sync-cell">
      {channels.map((c) => {
        const own = rows.filter((r) => r.channel === c.code)
        const summary = SUMMARY[summarize(own)]
        const review = reviews.find((r) => r.channel === c.code)
        const flag = review && review.status !== 'APPROVED' ? REVIEW[review.status] : null
        const content = (
          <>
            <span className="sync-channel">{c.name}</span>
            <span className={summary.badge}>{summary.label}</span>
            {flag && <span className={flag.badge}>{flag.label}</span>}
          </>
        )
        if (own.length === 0 && !review) {
          return <span key={c.code} className="sync-item" title={`${c.name}: sản phẩm chưa từng gửi lên kênh này`}>{content}</span>
        }
        return (
          <button key={c.code} type="button" className="sync-item sync-toggle" aria-expanded={open === c.code}
            aria-controls={`sync-detail-${productId}`} title={`${c.name}: ${summary.label}${flag ? `, ${flag.label.toLowerCase()}` : ''}. Bấm để xem chi tiết`}
            onClick={() => onToggle(c.code)}>
            {content}
          </button>
        )
      })}
    </div>
  )
}

/** Giá trị hub của 1 phần trên kênh: nội dung = ẩn/hiện, giá = giá của đúng kênh, tồn = tồn chung. */
function hubValue(product: Product, channel: string, aspect: SyncAspect): string {
  if (aspect === 'PRICE') return product.prices[channel] != null ? formatVnd(product.prices[channel]) : 'chưa có giá'
  if (aspect === 'STOCK') return `${product.stock} sản phẩm`
  return product.active ? 'đang hiện (tên, mô tả, ảnh, INCI)' : 'đã ẩn'
}

const VALUE_PREFIX: Record<SyncStatus, string> = {
  SYNCED: 'Trên sàn',
  PENDING: 'Sắp gửi',
  FAILED: 'Chưa gửi được',
}

interface DetailProps {
  product: Product
  channel: SyncChannel
  rows: SyncView[]
  review?: ReviewView
  onRetry: (productId: number, channel: string, aspect: SyncAspect) => Promise<void>
  onClose: () => void
}

export function SyncDetail({ product, channel, rows, review, onRetry, onClose }: DetailProps) {
  const productId = product.id
  const [retrying, setRetrying] = useState<SyncAspect | null>(null)
  const own = rows.filter((r) => r.channel === channel.code)
  const external = own.find((r) => r.externalId)?.externalId

  const retry = async (aspect: SyncAspect) => {
    setRetrying(aspect)
    try {
      await onRetry(productId, channel.code, aspect)
    } finally {
      setRetrying(null)
    }
  }

  return (
    <section className="sync-detail" id={`sync-detail-${productId}`} aria-label={`Đồng bộ ${channel.name}`}>
      <header className="sync-detail-head">
        <strong>Đồng bộ {channel.name}</strong>
        {external && <span className="muted">Mã trên sàn <code>{external}</code></span>}
        <button type="button" className="btn btn-ghost btn-sm" onClick={onClose}>Đóng</button>
      </header>
      <ul className="sync-parts">
        {ASPECTS.map(({ aspect, label }) => {
          const row = own.find((r) => r.aspect === aspect)
          return (
            <li key={aspect} className={row?.status === 'FAILED' ? 'sync-part sync-part-failed' : 'sync-part'}>
              <span className="sync-part-label">{label}</span>
              {!row ? (
                <span className="muted">Chưa gửi</span>
              ) : (
                <>
                  <span className="sync-part-status">
                    {STATUS_TEXT[row.status]}
                    {row.status === 'SYNCED' && row.syncedAt && <span className="muted"> · {time(row.syncedAt)}</span>}
                    {row.status === 'FAILED' && <span className="muted"> · sau {row.attempts} lần thử</span>}
                    {row.status === 'PENDING' && row.attempts > 0 && (
                      <span className="muted"> · đã thử {row.attempts} lần, thử lại lúc {time(row.nextAttemptAt)}</span>
                    )}
                  </span>
                  <span className="sync-part-value">
                    {VALUE_PREFIX[row.status]}: <strong>{hubValue(product, channel.code, aspect)}</strong>
                  </span>
                  {row.lastError && row.status !== 'SYNCED' && <span className="sync-error">{row.lastError}</span>}
                  {row.status === 'FAILED' && (
                    <button type="button" className="btn btn-sm" disabled={retrying === aspect} onClick={() => retry(aspect)}>
                      {retrying === aspect ? 'Đang gửi…' : 'Thử lại'}
                    </button>
                  )}
                </>
              )}
            </li>
          )
        })}
      </ul>
      {review && <ReviewDetail review={review} />}
    </section>
  )
}

/** Kết quả duyệt của sàn: trạng thái, giờ sàn báo, lý do + gợi ý sửa (nếu từ chối / khoá). */
function ReviewDetail({ review }: { review: ReviewView }) {
  const info = REVIEW[review.status]
  const bad = review.status === 'REJECTED' || review.status === 'BANNED'
  return (
    <div className={bad ? 'sync-review sync-review-bad' : 'sync-review'}>
      <span className="sync-part-label">Duyệt trên sàn</span>
      <span>
        <span className={info.badge}>{info.text}</span>
        <span className="muted"> · <code>{review.channelStatus}</code> · {time(review.channelUpdatedAt)}</span>
      </span>
      {bad && review.reasons.length === 0 && <span className="muted">Sàn không gửi lý do.</span>}
      {review.reasons.length > 0 && (
        <ul className="sync-review-reasons">
          {review.reasons.map((r, i) => (
            <li key={i}>
              {r.position && <span className="muted">{r.position}: </span>}
              <strong>{r.reason ?? 'Không rõ lý do'}</strong>
              {r.suggestion && <span className="sync-review-hint">Cách sửa: {r.suggestion}</span>}
            </li>
          ))}
        </ul>
      )}
      {bad && <span className="muted">Sửa sản phẩm theo lý do trên. Kênh có đồng bộ phần Nội dung sẽ tự gửi lại khi bấm Lưu.</span>}
    </div>
  )
}
