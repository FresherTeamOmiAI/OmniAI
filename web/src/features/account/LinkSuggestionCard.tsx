import { useCallback, useEffect, useState } from 'react'
import { ApiError } from '../../shared/lib/http'
import { confirmSuggestion, fetchLinkSuggestions, rejectSuggestion } from './api'
import type { LinkChannel, LinkedView, LinkProblem, LinkSuggestion } from './types'

// "Có phải bạn cũng mua ở X?" (US-37, T-37.5, SRS UC-11). Hub gợi ý người mua sàn chưa liên kết giống khách
// (T-37.4); chỉ gắn khi khách tick đồng ý và bấm xác nhận, "Không phải tôi" thì không gợi ý lại.
// API không trả tên, SĐT của người mua (gợi ý có thể sai người) nên thẻ chỉ có sàn, số đơn, ngày đơn gần nhất, lý do.

const CHANNEL_LABEL: Record<LinkChannel, string> = { SHOPEE: 'Shopee', TIKTOK: 'TikTok Shop' }

/** Mã bằng chứng của IdentitySimilarity → câu cho khách. Mã lạ thì bỏ qua. */
const REASON_LABEL: Record<string, string> = {
  NAME_SAME: 'cùng họ tên người nhận',
  NAME_PARTIAL: 'họ tên người nhận gần giống',
  NAME_GIVEN_ONLY: 'trùng tên người nhận',
  PHONE_SAME: 'cùng số điện thoại nhận hàng',
  PHONE_TAIL_SAME: 'trùng các số cuối điện thoại nhận hàng',
  EMAIL_SAME: 'cùng email',
  DISTRICT_SAME: 'cùng quận/huyện giao hàng',
  PROVINCE_SAME: 'cùng tỉnh/thành giao hàng',
  SKU_SHARED: 'từng mua sản phẩm giống bạn',
}

function reasonText(reasons: string[]): string | null {
  const labels = reasons.map((r) => REASON_LABEL[r]).filter((l): l is string => Boolean(l))
  return labels.length > 0 ? labels.join(', ') : null
}

const formatDate = (iso: string) => new Date(iso).toLocaleDateString('vi-VN', { day: '2-digit', month: '2-digit', year: 'numeric' })

function suggestionErrorText(err: unknown): string {
  if (!(err instanceof ApiError)) return 'Không kết nối được máy chủ, bạn thử lại sau nhé.'
  const problem = err.problem as LinkProblem | null
  switch (problem?.code) {
    case 'suggestion_stale':
      return 'Gợi ý này không còn phù hợp nữa nên shop đã cập nhật lại danh sách.'
    case 'identity_already_linked':
      return 'Tài khoản sàn này vừa được liên kết với một tài khoản khác.'
  }
  if (err.status === 404) return 'Gợi ý này đã được xử lý hoặc không còn.'
  return err.message
}

interface Props {
  token: string
  /** Đổi giá trị thì tải lại (vd. vừa liên kết thêm sàn: có thêm mốc để so). */
  reloadKey: number
  onLinked: (view: LinkedView) => void
  onUnauthorized: (err: unknown) => boolean
}

/** Danh sách gợi ý; không có gợi ý thì không hiện gì. */
export function LinkSuggestionCard({ token, reloadKey, onLinked, onUnauthorized }: Props) {
  const [suggestions, setSuggestions] = useState<LinkSuggestion[]>([])
  const [notice, setNotice] = useState<string | null>(null)

  const reload = useCallback(async () => {
    try {
      setSuggestions(await fetchLinkSuggestions(token))
    } catch (err) {
      // Gợi ý là phần phụ: lỗi tải thì ẩn đi, không chặn các cách liên kết khác.
      if (!onUnauthorized(err)) setSuggestions([])
    }
  }, [token, onUnauthorized])

  useEffect(() => {
    let alive = true
    fetchLinkSuggestions(token)
      .then((list) => alive && setSuggestions(list))
      .catch((err: unknown) => alive && !onUnauthorized(err) && setSuggestions([]))
    return () => {
      alive = false
    }
  }, [token, reloadKey, onUnauthorized])

  function remove(id: number) {
    setSuggestions((prev) => prev.filter((s) => s.id !== id))
  }

  if (suggestions.length === 0 && !notice) return null

  return (
    <section className="link-card link-suggestions" aria-labelledby="link-suggestions-title">
      <h2 id="link-suggestions-title">Gợi ý liên kết</h2>
      {notice && <p className="notice" role="status">{notice}</p>}
      {suggestions.length > 0 && (
        <ul className="link-requests" aria-live="polite">
          {suggestions.map((s) => (
            <SuggestionItem key={s.id} suggestion={s} token={token} onUnauthorized={onUnauthorized}
                            onLinked={(view) => {
                              remove(s.id)
                              setNotice(null)
                              onLinked(view)
                            }}
                            onRejected={() => {
                              remove(s.id)
                              setNotice(`Đã ghi nhận. Shop sẽ không gợi ý tài khoản ${CHANNEL_LABEL[s.channel]} này nữa.`)
                            }}
                            onGone={(message) => {
                              setNotice(message)
                              void reload()
                            }} />
          ))}
        </ul>
      )}
    </section>
  )
}

interface ItemProps {
  suggestion: LinkSuggestion
  token: string
  onLinked: (view: LinkedView) => void
  onRejected: () => void
  /** Gợi ý không còn (đã xử lý, điểm tụt, người mua thuộc khách khác): báo ở đầu thẻ rồi tải lại. */
  onGone: (message: string) => void
  onUnauthorized: (err: unknown) => boolean
}

function SuggestionItem({ suggestion, token, onLinked, onRejected, onGone, onUnauthorized }: ItemProps) {
  const [consent, setConsent] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const channel = CHANNEL_LABEL[suggestion.channel]
  const why = reasonText(suggestion.reasons)
  const titleId = `link-suggestion-${suggestion.id}`

  async function run(action: () => Promise<void>) {
    setBusy(true)
    setError(null)
    try {
      await action()
    } catch (err) {
      if (onUnauthorized(err)) return
      const text = suggestionErrorText(err)
      if (err instanceof ApiError && (err.status === 404 || err.status === 409)) onGone(text)
      else setError(text)
    } finally {
      setBusy(false)
    }
  }

  const confirm = () => run(async () => onLinked(await confirmSuggestion(token, suggestion.id)))
  const reject = () => run(async () => {
    await rejectSuggestion(token, suggestion.id)
    onRejected()
  })

  return (
    <li className="link-request" aria-labelledby={titleId}>
      <p className="link-request-title" id={titleId}>
        Có phải bạn cũng mua ở <strong>{channel}</strong>?
      </p>
      <p className="muted link-suggestion-detail">
        Shop thấy một tài khoản {channel} chưa liên kết đã đặt {suggestion.orderCount} đơn
        {suggestion.lastOrderAt && <>, gần nhất ngày {formatDate(suggestion.lastOrderAt)}</>}
        {why && <>, có {why} với các đơn của bạn</>}.
      </p>
      {suggestion.reviewed && <p className="link-suggestion-reviewed">Nhân viên shop đã kiểm tra gợi ý này.</p>}
      <small className="muted">
        Shop chỉ liên kết khi bạn xác nhận. Không phải bạn thì bấm "Không phải tôi", shop sẽ không hỏi lại.
      </small>
      <label className="login-consent">
        <input type="checkbox" checked={consent} onChange={(e) => setConsent(e.target.checked)} />
        <span>
          Đây là tài khoản của tôi. Tôi đồng ý cho shop gộp lịch sử chat và đơn hàng của tài khoản {channel} này vào tài
          khoản web, để tư vấn và ghi nhớ tôi ở các kênh (Luật Bảo vệ dữ liệu cá nhân).
        </span>
      </label>
      {error && <p className="error" role="alert">{error}</p>}
      <div className="login-actions">
        <button type="button" className="btn btn-primary" onClick={confirm} disabled={busy || !consent}>
          {busy ? 'Đang xử lý…' : 'Đúng, liên kết'}
        </button>
        <button type="button" className="btn btn-ghost" onClick={reject} disabled={busy}>Không phải tôi</button>
      </div>
    </li>
  )
}
