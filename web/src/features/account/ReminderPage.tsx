import { useCallback, useEffect, useState } from 'react'
import { Link } from 'react-router'
import { ApiError } from '../../shared/lib/http'
import { dismissReminder, fetchReminders, setReminderConsent } from './api'
import { logout, useCustomerSession } from './session'
import type { ReminderItem, Reminders } from './types'

// Nhắc mua lại & hạn dùng sau mở (US-39, T-39.2, decisions #96). Chỉ hiện ở trang này, shop không nhắn ra Shopee /
// TikTok. Khách tự bật (consent REMINDER), tắt thì shop xoá mọi nhắc đã tính.

const CHANNEL_LABEL: Record<ReminderItem['channel'], string> = { WEB: 'web', SHOPEE: 'Shopee', TIKTOK: 'TikTok Shop' }

const day = (iso: string) => new Date(`${iso}T00:00:00`).toLocaleDateString('vi-VN')

function message(item: ReminderItem): string {
  return item.kind === 'REPURCHASE'
    ? `Có thể sắp dùng hết, khoảng ngày ${day(item.eventOn)}.`
    : `Hết hạn sau mở khoảng ngày ${day(item.eventOn)}, nên thay chai mới.`
}

function errorText(err: unknown): string {
  return err instanceof ApiError ? err.message : 'Không kết nối được máy chủ, bạn thử lại sau nhé.'
}

/** Trang /account/reminders. Chưa đăng nhập thì mời đăng nhập rồi quay lại. */
export function ReminderPage() {
  const session = useCustomerSession()
  return (
    <main id="main" tabIndex={-1} className="account">
      {session
        ? <ReminderPanel key={session.customer.id} token={session.token} />
        : (
          <div className="login-form">
            <h1>Nhắc mua lại</h1>
            <p className="muted">Shop ước tính khi nào bạn sắp dùng hết sản phẩm đã mua để nhắc trên trang này.</p>
            <Link to={`/login?next=${encodeURIComponent('/account/reminders')}`} className="btn btn-primary">
              Đăng nhập để xem
            </Link>
          </div>
        )}
    </main>
  )
}

export function ReminderPanel({ token }: { token: string }) {
  const [data, setData] = useState<Reminders | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)

  const fail = useCallback((err: unknown) => {
    if (err instanceof ApiError && err.status === 401) {
      logout()
      return
    }
    setError(errorText(err))
  }, [])

  useEffect(() => {
    let alive = true
    fetchReminders(token)
      .then((d) => alive && setData(d))
      .catch((err: unknown) => alive && fail(err))
    return () => {
      alive = false
    }
  }, [token, fail])

  async function toggle(enabled: boolean) {
    setBusy(true)
    setError(null)
    try {
      setData(await setReminderConsent(token, enabled))
    } catch (err) {
      fail(err)
    } finally {
      setBusy(false)
    }
  }

  async function dismiss(id: number) {
    setBusy(true)
    setError(null)
    try {
      await dismissReminder(token, id)
      setData((d) => d && { ...d, items: d.items.filter((i) => i.id !== id) })
    } catch (err) {
      fail(err)
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="link-page">
      <header className="link-head">
        <h1>Nhắc mua lại</h1>
        <p className="muted">
          Shop ước tính ngày bạn dùng hết (theo dung tích và cách dùng thông thường) và hạn dùng sau khi mở của sản phẩm
          đã mua trên web và các sàn đã liên kết. Nhắc chỉ hiện ở đây, shop không nhắn qua Shopee hay TikTok.
        </p>
      </header>

      {error && <p className="error" role="alert">{error}</p>}
      {!data && !error && <p className="muted">Đang tải…</p>}

      {data && (
        <section className="link-card" aria-labelledby="reminder-consent">
          <h2 id="reminder-consent">{data.enabled ? 'Đang bật nhắc' : 'Chưa bật nhắc'}</h2>
          <label className="login-consent">
            <input type="checkbox" checked={data.enabled} disabled={busy}
              onChange={(e) => void toggle(e.target.checked)} />
            <span>Tôi đồng ý để shop dùng lịch sử đơn hàng để nhắc mua lại và hạn dùng sản phẩm.</span>
          </label>
          {data.enabled && <p className="muted small">Tắt thì shop xoá mọi nhắc đã tính cho bạn.</p>}
        </section>
      )}

      {data?.enabled && (
        <section className="link-card" aria-labelledby="reminder-list">
          <h2 id="reminder-list">Đến hạn</h2>
          {data.items.length === 0
            ? <p className="muted">Chưa có sản phẩm nào sắp hết. Shop sẽ hiện nhắc ở đây khi tới lúc.</p>
            : (
              <ul className="data-rows">
                {data.items.map((item) => (
                  <li key={item.id} className="data-row">
                    <div>
                      <strong>{item.productName}</strong>
                      <span className="muted"> · mua trên {CHANNEL_LABEL[item.channel]}</span>
                      <div className="muted small">{message(item)}</div>
                    </div>
                    <span className="login-actions">
                      <Link to={`/products/${item.productId}`} className="btn btn-ghost btn-sm">Xem sản phẩm</Link>
                      <button type="button" className="btn btn-ghost btn-sm" disabled={busy}
                        aria-label={`Bỏ qua nhắc ${item.productName}`} onClick={() => void dismiss(item.id)}>
                        Bỏ qua
                      </button>
                    </span>
                  </li>
                ))}
              </ul>
            )}
        </section>
      )}
    </div>
  )
}
