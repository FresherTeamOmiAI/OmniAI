import { useCallback, useEffect, useState } from 'react'
import { Link, useNavigate } from 'react-router'
import { ApiError } from '../../shared/lib/http'
import { deleteMyConversation, fetchMyConversations, type MyConversation, deleteSkinProfile, erasePersonalData, exportPersonalData, fetchPersonalData, unlinkIdentity } from './api'
import { logout, useCustomerSession, type CustomerSession } from './session'
import type { ConsentEntry, ConsentType, IdentityData, PersonalDataOverview } from './types'

// Trang dữ liệu cá nhân (US-30, SRS UC-12): xem, tải về, gỡ liên kết kênh, rút đồng ý dữ liệu sức khoẻ, xoá tài khoản.
// Xoá tài khoản xác nhận 2 bước: bấm "Xoá tài khoản" rồi gõ lại email.

const CHANNEL_LABEL: Record<IdentityData['channel'], string> = { WEB: 'Web', SHOPEE: 'Shopee', TIKTOK: 'TikTok Shop' }

const CONSENT_LABEL: Record<ConsentType, string> = {
  PERSONAL_DATA: 'Xử lý dữ liệu cá nhân (tài khoản web)',
  CHANNEL_LINK: 'Liên kết tài khoản sàn',
  HEALTH_DATA: 'Lưu hồ sơ da (dữ liệu sức khoẻ)',
  REMINDER: 'Nhắc mua lại, hạn dùng',
}

const dateTime = (iso: string) =>
  new Date(iso).toLocaleString('vi-VN', { dateStyle: 'short', timeStyle: 'short' })

function errorText(err: unknown): string {
  if (!(err instanceof ApiError)) return 'Không kết nối được máy chủ, bạn thử lại sau nhé.'
  return err.message
}

/** Trang /account/data. Chưa đăng nhập thì mời đăng nhập rồi quay lại. */
export function PersonalDataPage() {
  const session = useCustomerSession()
  return (
    <main id="main" tabIndex={-1} className="account">
      {session
        ? <DataPanel key={session.customer.id} session={session} />
        : (
          <div className="login-form">
            <h1>Dữ liệu của tôi</h1>
            <p className="muted">Xem, tải về hoặc xoá dữ liệu shop đang lưu về bạn.</p>
            <Link to={`/login?next=${encodeURIComponent('/account/data')}`} className="btn btn-primary">
              Đăng nhập để xem
            </Link>
          </div>
        )}
    </main>
  )
}

function DataPanel({ session }: { session: CustomerSession }) {
  const customerId = session.customer.id
  const navigate = useNavigate()
  const [data, setData] = useState<PersonalDataOverview | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [notice, setNotice] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const [confirmUnlink, setConfirmUnlink] = useState<number | null>(null)
  const [conversations, setConversations] = useState<MyConversation[] | null>(null)
  const [confirmConversation, setConfirmConversation] = useState<number | null>(null)
  const [confirmProfile, setConfirmProfile] = useState(false)
  const [eraseStep, setEraseStep] = useState(false)
  const [eraseEmail, setEraseEmail] = useState('')

  /** 401: phiên hết hạn hoặc tài khoản đã bị xoá. */
  const fail = useCallback((err: unknown) => {
    if (err instanceof ApiError && err.status === 401) {
      logout()
      return
    }
    setError(errorText(err))
  }, [])

  const reload = useCallback(async () => {
    try {
      setData(await fetchPersonalData())
      setConversations(await fetchMyConversations())
      setError(null)
    } catch (err) {
      fail(err)
    }
  }, [customerId, fail])

  useEffect(() => {
    let alive = true
    fetchMyConversations().then((c) => alive && setConversations(c)).catch(() => undefined)
    fetchPersonalData()
      .then((d) => alive && setData(d))
      .catch((err: unknown) => alive && fail(err))
    return () => {
      alive = false
    }
  }, [customerId, fail])

  async function run(action: () => Promise<unknown>, done: string) {
    setBusy(true)
    setError(null)
    setNotice(null)
    try {
      await action()
      setNotice(done)
      await reload()
    } catch (err) {
      fail(err)
    } finally {
      setBusy(false)
    }
  }

  async function download() {
    setBusy(true)
    setError(null)
    try {
      const json = await exportPersonalData()
      const blob = new Blob([JSON.stringify(json, null, 2)], { type: 'application/json' })
      const url = URL.createObjectURL(blob)
      const a = document.createElement('a')
      a.href = url
      a.download = 'omniai-du-lieu-ca-nhan.json'
      a.click()
      URL.revokeObjectURL(url)
    } catch (err) {
      fail(err)
    } finally {
      setBusy(false)
    }
  }

  async function erase() {
    setBusy(true)
    setError(null)
    try {
      await erasePersonalData(eraseEmail)
      logout()
      navigate('/', { replace: true })
    } catch (err) {
      fail(err)
      setBusy(false)
    }
  }

  if (!data) {
    return (
      <div className="link-page">
        <h1>Dữ liệu của tôi</h1>
        {error ? <p className="error" role="alert">{error}</p> : <p className="muted">Đang tải…</p>}
      </div>
    )
  }

  const emailMatches = eraseEmail.trim().toLowerCase() === data.customer.email.toLowerCase()

  return (
    <div className="link-page">
      <header className="link-head">
        <h1>Dữ liệu của tôi</h1>
        <p className="muted">
          Bạn có quyền xem, tải về, gỡ liên kết và xoá dữ liệu shop đang lưu về bạn (Luật Bảo vệ dữ liệu cá nhân).
        </p>
      </header>

      {notice && <p className="notice" role="status">{notice}</p>}
      {error && <p className="error" role="alert">{error}</p>}

      <section className="link-card" aria-labelledby="data-summary">
        <h2 id="data-summary">Shop đang lưu</h2>
        <dl className="data-list">
          <dt>Email</dt><dd>{data.customer.email}</dd>
          <dt>Tạo tài khoản</dt><dd>{dateTime(data.customer.createdAt)}</dd>
          <dt>Hội thoại</dt><dd>{data.conversations} hội thoại, {data.messages} tin nhắn</dd>
          <dt>Đơn hàng</dt><dd>{data.orders} đơn</dd>
          <dt>Hồ sơ da</dt>
          <dd>{data.hasSkinProfile ? 'Có' : 'Chưa có'} · <Link to="/account/profile">{data.hasSkinProfile ? 'Xem, sửa' : 'Khai hồ sơ da'}</Link></dd>
        </dl>
        <button type="button" className="btn btn-ghost" onClick={download} disabled={busy}>
          Tải dữ liệu về (JSON)
        </button>
      </section>

      <section className="link-card" aria-labelledby="data-identities">
        <h2 id="data-identities">Kênh đã liên kết</h2>
        <ul className="data-rows">
          {data.identities.map((i) => (
            <li key={i.id} className="data-row">
              <div>
                <strong>{CHANNEL_LABEL[i.channel]}</strong>
                <span className="muted"> · {i.channel === 'WEB' ? 'tài khoản đăng nhập' : i.externalId}</span>
                {i.consentAt && <div className="muted small">Đồng ý lúc {dateTime(i.consentAt)}</div>}
              </div>
              {i.unlinkable && (confirmUnlink === i.id
                ? (
                  <span className="login-actions">
                    <button type="button" className="btn btn-danger btn-sm" disabled={busy}
                      onClick={() => run(() => unlinkIdentity(i.id), `Đã gỡ liên kết ${CHANNEL_LABEL[i.channel]}.`)
                        .then(() => setConfirmUnlink(null))}>
                      Gỡ thật
                    </button>
                    <button type="button" className="btn btn-ghost btn-sm" onClick={() => setConfirmUnlink(null)}>Huỷ</button>
                  </span>
                )
                : (
                  <button type="button" className="btn btn-ghost btn-sm" onClick={() => setConfirmUnlink(i.id)}>
                    Gỡ liên kết
                  </button>
                ))}
            </li>
          ))}
        </ul>
        <p className="muted small">
          Gỡ liên kết thì bot trên sàn đó không còn thấy hồ sơ da, đơn hàng của bạn. Muốn liên kết lại, vào{' '}
          <Link to="/account/link">Liên kết sàn</Link>.
        </p>
      </section>

      <section className="link-card" aria-labelledby="data-conversations">
        <h2 id="data-conversations">Hội thoại của tôi</h2>
        {conversations === null ? <p className="muted">Đang tải…</p> : conversations.length === 0 ? (
          <p className="muted">Chưa có hội thoại nào gắn với tài khoản.</p>
        ) : (
          <ul className="data-rows">
            {conversations.map((c) => (
              <li key={c.id} className="data-row">
                <div>
                  <strong>{c.channel === 'WEB' ? 'Web' : CHANNEL_LABEL[c.channel]}</strong>
                  <span className="muted"> · {c.messageCount} tin · gần nhất {dateTime(c.lastMessageAt)}</span>
                </div>
                {confirmConversation === c.id ? (
                  <span className="login-actions">
                    <button type="button" className="btn btn-danger btn-sm" disabled={busy}
                      onClick={() => run(() => deleteMyConversation(c.id), 'Đã xoá hội thoại và mọi tin trong đó.')
                        .then(() => setConfirmConversation(null))}>
                      Xoá hẳn
                    </button>
                    <button type="button" className="btn btn-ghost btn-sm" onClick={() => setConfirmConversation(null)}>Huỷ</button>
                  </span>
                ) : (
                  <button type="button" className="btn btn-ghost btn-sm" onClick={() => setConfirmConversation(c.id)}>
                    Xoá hội thoại…
                  </button>
                )}
              </li>
            ))}
          </ul>
        )}
        <p className="muted small">Xoá thì shop xoá mọi tin của hội thoại đó, không khôi phục được. Số đo độ trễ giữ ở dạng ẩn danh.</p>
      </section>

      {data.hasSkinProfile && (
        <section className="link-card" aria-labelledby="data-health">
          <h2 id="data-health">Dữ liệu sức khoẻ</h2>
          <p className="muted">Rút đồng ý thì shop xoá hồ sơ da (loại da, vấn đề da, dị ứng, mang thai).</p>
          {confirmProfile
            ? (
              <span className="login-actions">
                <button type="button" className="btn btn-danger" disabled={busy}
                  onClick={() => run(() => deleteSkinProfile(), 'Đã xoá hồ sơ da.').then(() => setConfirmProfile(false))}>
                  Xoá hồ sơ da
                </button>
                <button type="button" className="btn btn-ghost" onClick={() => setConfirmProfile(false)}>Huỷ</button>
              </span>
            )
            : (
              <button type="button" className="btn btn-ghost" onClick={() => setConfirmProfile(true)}>
                Rút đồng ý, xoá hồ sơ da
              </button>
            )}
        </section>
      )}

      <section className="link-card" aria-labelledby="data-consents">
        <h2 id="data-consents">Lịch sử đồng ý</h2>
        {data.consents.length === 0
          ? <p className="muted">Chưa có.</p>
          : (
            <ul className="data-rows">
              {data.consents.map((c: ConsentEntry, idx) => (
                <li key={idx} className="data-row">
                  <span>{CONSENT_LABEL[c.type]}</span>
                  <span className={c.action === 'GRANTED' ? 'muted' : 'error'}>
                    {c.action === 'GRANTED' ? 'Đồng ý' : 'Rút'} · {dateTime(c.at)}
                  </span>
                </li>
              ))}
            </ul>
          )}
      </section>

      <section className="link-card data-danger" aria-labelledby="data-erase">
        <h2 id="data-erase">Xoá tài khoản</h2>
        <p className="muted">
          Shop xoá tài khoản, hồ sơ da, hội thoại và gỡ mọi liên kết kênh. Đơn hàng được giữ lại cho thống kê nhưng không
          còn gắn với bạn. Không hoàn tác được.
        </p>
        {!eraseStep
          ? (
            <button type="button" className="btn btn-danger" onClick={() => setEraseStep(true)}>Xoá tài khoản…</button>
          )
          : (
            <form className="data-erase-form" onSubmit={(e) => { e.preventDefault(); if (emailMatches) void erase() }}>
              <label htmlFor="erase-email">
                Gõ lại email <strong>{data.customer.email}</strong> để xác nhận
              </label>
              <input id="erase-email" type="email" autoComplete="off" value={eraseEmail}
                onChange={(e) => setEraseEmail(e.target.value)} />
              <span className="login-actions">
                <button type="submit" className="btn btn-danger" disabled={busy || !emailMatches}>Xoá vĩnh viễn</button>
                <button type="button" className="btn btn-ghost" onClick={() => { setEraseStep(false); setEraseEmail('') }}>
                  Huỷ
                </button>
              </span>
            </form>
          )}
      </section>
    </div>
  )
}
