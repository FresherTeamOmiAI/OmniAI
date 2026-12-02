import { useState, type FormEvent } from 'react'
import { ApiError } from '../../shared/lib/http'
import { claimOrder } from './api'
import type { LinkChannel, LinkedView, LinkProblem } from './types'

// Liên kết bằng mã đơn sàn (US-26, SRS UC-10): mã đơn + 3 số cuối SĐT nhận hàng + đồng ý.
// Hub tra đơn qua Order API của sàn; khớp thì gắn tài khoản người mua của đơn vào tài khoản web.

const CHANNEL_LABEL: Record<LinkChannel, string> = { SHOPEE: 'Shopee', TIKTOK: 'TikTok Shop' }

function claimErrorText(err: unknown): string {
  if (!(err instanceof ApiError)) return 'Không kết nối được máy chủ, bạn thử lại sau nhé.'
  const problem = err.problem as (LinkProblem & { attemptsLeft?: number; retryAfterSeconds?: number }) | null
  switch (problem?.code) {
    case 'order_claim_invalid':
      return `Không tìm thấy đơn hoặc 3 số cuối điện thoại không khớp. Bạn còn ${problem.attemptsLeft ?? 0} lần thử.`
    case 'link_locked': {
      const minutes = Math.ceil((problem.retryAfterSeconds ?? 60) / 60)
      return `Bạn nhập sai quá nhiều lần. Thử lại sau khoảng ${minutes} phút nhé.`
    }
    case 'identity_already_linked':
      return 'Tài khoản sàn của đơn này đã được liên kết với một tài khoản khác.'
    case 'order_lookup_unavailable':
      return problem.detail ?? 'Chưa tra được đơn trên sàn, bạn thử lại sau nhé.'
  }
  return err.message
}

interface Props {
  token: string
  onLinked: (view: LinkedView) => void
  onUnauthorized: (err: unknown) => boolean
}

export function OrderClaimCard({ token, onLinked, onUnauthorized }: Props) {
  const [channel, setChannel] = useState<LinkChannel>('SHOPEE')
  const [orderId, setOrderId] = useState('')
  const [last3, setLast3] = useState('')
  const [consent, setConsent] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)

  const valid = orderId.trim().length >= 4 && /^\d{3}$/.test(last3) && consent

  async function submit(e: FormEvent) {
    e.preventDefault()
    if (!valid) return
    setBusy(true)
    setError(null)
    try {
      onLinked(await claimOrder(token, channel, orderId.trim(), last3))
      setOrderId('')
      setLast3('')
      setConsent(false)
    } catch (err) {
      if (!onUnauthorized(err)) setError(claimErrorText(err))
    } finally {
      setBusy(false)
    }
  }

  return (
    <section className="link-card" aria-labelledby="order-claim-title">
      <h2 id="order-claim-title">Hoặc liên kết bằng mã đơn</h2>
      <p className="muted">
        Đã mua của shop trên sàn? Nhập mã đơn và 3 số cuối số điện thoại nhận hàng của đơn đó.
      </p>
      <form className="order-claim-form" onSubmit={submit} noValidate>
        <label>
          Sàn
          <select value={channel} onChange={(e) => setChannel(e.target.value as LinkChannel)}>
            <option value="SHOPEE">{CHANNEL_LABEL.SHOPEE}</option>
            <option value="TIKTOK">{CHANNEL_LABEL.TIKTOK}</option>
          </select>
        </label>
        <label>
          Mã đơn
          <input value={orderId} onChange={(e) => setOrderId(e.target.value)} maxLength={64} autoComplete="off"
                 spellCheck={false} placeholder={channel === 'SHOPEE' ? 'vd. 2612ABCDEF0001' : 'vd. 576461413038785752'} />
        </label>
        <label>
          3 số cuối SĐT nhận hàng
          <input value={last3} onChange={(e) => setLast3(e.target.value.replace(/\D/g, '').slice(0, 3))}
                 inputMode="numeric" autoComplete="off" placeholder="456" className="order-claim-last3" />
        </label>
        <label className="login-consent">
          <input type="checkbox" checked={consent} onChange={(e) => setConsent(e.target.checked)} />
          <span>
            Tôi đồng ý cho shop gộp lịch sử chat và đơn hàng của tài khoản {CHANNEL_LABEL[channel]} đã đặt đơn này vào
            tài khoản web, để tư vấn và ghi nhớ tôi ở các kênh (Luật Bảo vệ dữ liệu cá nhân).
          </span>
        </label>
        {error && <p className="error" role="alert">{error}</p>}
        <button type="submit" className="btn btn-primary" disabled={busy || !valid}>
          {busy ? 'Đang kiểm tra…' : 'Liên kết bằng mã đơn'}
        </button>
      </form>
    </section>
  )
}
