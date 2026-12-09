import { useCallback, useEffect, useState, type FormEvent } from 'react'
import { Link, useSearchParams } from 'react-router'
import { formatVnDateTime } from '../../shared/lib/format'
import { ApiError } from '../../shared/lib/http'
import type { Page } from '../../shared/types'
import { LoginForm, loadToken, saveToken } from '../product-admin'
import {
  approveSuggestion, getCustomer, getInterests, getSuggestion, listAudit, listSuggestions, rejectSuggestion, scanCustomer,
  searchCustomers, unlinkIdentity,
  type AuditRow, type Channel, type CustomerDetail, type CustomerSummary, type InterestRow, type MarketChannel, type ProfileView,
  type SuggestionDetail, type SuggestionRow, type SuggestionView,
} from './api'

// Admin > Danh tính (US-38, T-38.1, SRS UC-23): duyệt / bác gợi ý gộp danh tính, tách liên kết sai, xem nhật ký.
// Admin không gắn liên kết thay khách (C-01, decisions #90): "Duyệt" chỉ báo khách là shop đã kiểm, khách vẫn tự
// xác nhận trên /account/link. Owner: TuTM.

type Tab = 'suggestions' | 'customers' | 'audit'
const TABS: { value: Tab; label: string }[] = [
  { value: 'suggestions', label: 'Gợi ý gộp' },
  { value: 'customers', label: 'Khách & liên kết' },
  { value: 'audit', label: 'Nhật ký' },
]

const CHANNEL_LABEL: Record<Channel, string> = { WEB: 'Web', SHOPEE: 'Shopee', TIKTOK: 'TikTok Shop' }

const VIEWS: { value: SuggestionView; label: string }[] = [
  { value: 'TO_REVIEW', label: 'Chờ duyệt' },
  { value: 'APPROVED', label: 'Đã duyệt, chờ khách' },
  { value: 'REJECTED', label: 'Đã bác' },
  { value: 'DECIDED', label: 'Khách đã trả lời' },
  { value: 'ALL', label: 'Tất cả' },
]

/** Mã bằng chứng của IdentitySimilarity → nhãn cho admin. */
const REASON_LABEL: Record<string, string> = {
  NAME_SAME: 'cùng họ tên',
  NAME_PARTIAL: 'họ tên gần giống',
  NAME_GIVEN_ONLY: 'trùng tên',
  PHONE_SAME: 'cùng SĐT',
  PHONE_TAIL_SAME: 'trùng số cuối SĐT',
  EMAIL_SAME: 'cùng email',
  DISTRICT_SAME: 'cùng quận/huyện',
  PROVINCE_SAME: 'cùng tỉnh/thành',
  SKU_SHARED: 'mua chung sản phẩm',
}

const LINKED_BY_LABEL: Record<string, string> = {
  OTP: 'Đăng nhập OTP',
  DEEP_LINK: 'Deep link',
  LINK_CODE: 'Mã OMNI',
  ORDER_CLAIM: 'Mã đơn + SĐT',
  PROBABILISTIC_CONFIRMED: 'Gợi ý, khách xác nhận',
}

const ACTION_LABEL: Record<AuditRow['action'], string> = {
  APPROVE_SUGGESTION: 'Duyệt gợi ý',
  REJECT_SUGGESTION: 'Bác gợi ý',
  UNLINK: 'Tách liên kết',
}

const reasonText = (reasons: string[]) => reasons.map((r) => REASON_LABEL[r] ?? r).join(', ') || '—'
const percent = (score: number) => `${Math.round(score * 100)}%`

function stateBadge(s: SuggestionRow): { label: string; badge: string } {
  if (s.status === 'CONFIRMED') return { label: 'Khách đã xác nhận', badge: 'badge-on' }
  if (s.status === 'REJECTED') return { label: 'Khách từ chối', badge: 'badge-off' }
  if (s.review === 'APPROVED') return { label: 'Đã duyệt, chờ khách', badge: 'badge-on' }
  if (s.review === 'REJECTED') return { label: 'Đã bác', badge: 'badge-off badge-disabled' }
  return { label: 'Chờ duyệt', badge: 'badge-warn' }
}

interface Session {
  token: string
  /** Lỗi 401 thì đăng xuất, còn lại trả message để hiện. */
  fail: (e: unknown) => string | null
}

export function IdentityAdminPage() {
  const [token, setToken] = useState<string | null>(loadToken)
  const [notice, setNotice] = useState<string | null>(null)
  const logout = useCallback((message: string | null = null) => {
    saveToken(null)
    setNotice(message)
    setToken(null)
  }, [])
  const fail = useCallback((e: unknown) => {
    if (e instanceof ApiError && e.status === 401) {
      logout('Phiên đăng nhập không còn hợp lệ, hãy đăng nhập lại.')
      return null
    }
    return (e as Error).message
  }, [logout])
  const login = (t: string) => {
    saveToken(t)
    setNotice(null)
    setToken(t)
  }
  return (
    <main id="main" tabIndex={-1} className="admin">
      {token ? <Workspace session={{ token, fail }} onLogout={() => logout()} /> : <LoginForm notice={notice} onLogin={login} />}
    </main>
  )
}

function Workspace({ session, onLogout }: { session: Session; onLogout: () => void }) {
  const [params, setParams] = useSearchParams()
  const raw = params.get('tab')
  const tab: Tab = raw === 'customers' || raw === 'audit' ? raw : 'suggestions'
  const customerId = Number(params.get('customer')) || null
  const openCustomer = (id: number) => setParams({ tab: 'customers', customer: String(id) })

  return (
    <>
      <div className="admin-header">
        <h1>Danh tính khách</h1>
        <button type="button" className="btn" onClick={onLogout}>Đăng xuất</button>
      </div>
      <p className="admin-intro">
        Hub gợi ý những tài khoản sàn có vẻ cùng một khách. Duyệt chỉ báo cho khách biết shop đã kiểm tra, khách vẫn phải tự
        bấm đồng ý mới được gộp. Bác thì khách không thấy gợi ý đó nữa. Tách gỡ ngay một liên kết sai. Thao tác nào cũng
        được ghi vào nhật ký.
      </p>
      <div className="promo-chips identity-tabs" role="tablist" aria-label="Mục">
        {TABS.map((t) => (
          <button key={t.value} type="button" role="tab" aria-selected={tab === t.value}
            className={tab === t.value ? 'chip chip-active' : 'chip'} onClick={() => setParams({ tab: t.value })}>
            {t.label}
          </button>
        ))}
      </div>
      {tab === 'suggestions' && <SuggestionsTab session={session} onOpenCustomer={openCustomer} />}
      {tab === 'customers' && <CustomersTab session={session} customerId={customerId} onOpenCustomer={openCustomer} />}
      {tab === 'audit' && <AuditTab session={session} onOpenCustomer={openCustomer} />}
    </>
  )
}

// ---------- Gợi ý ----------

function SuggestionsTab({ session, onOpenCustomer }: { session: Session; onOpenCustomer: (id: number) => void }) {
  const [view, setView] = useState<SuggestionView>('TO_REVIEW')
  const [channel, setChannel] = useState<'' | MarketChannel>('')
  const [page, setPage] = useState(0)
  const [reload, setReload] = useState(0)
  const [result, setResult] = useState<{ key: string; page: Page<SuggestionRow> | null } | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [status, setStatus] = useState<string | null>(null)
  const [openId, setOpenId] = useState<number | null>(null)
  const { token, fail } = session
  const key = `${view}|${channel}|${page}|${reload}`
  const loading = result?.key !== key
  const data = result?.page ?? null

  useEffect(() => {
    let current = true
    listSuggestions(token, view, channel, page)
      .then((p) => { if (current) { setResult({ key, page: p }); setError(null) } })
      .catch((e) => {
        if (!current) return
        setResult((r) => ({ key, page: r?.page ?? null }))
        setError(fail(e))
      })
    return () => { current = false }
  }, [token, view, channel, page, key, fail])

  const totalPages = data ? Math.max(1, Math.ceil(data.total / data.size)) : 1
  const done = (message: string) => {
    setStatus(message)
    setOpenId(null)
    setReload((n) => n + 1)
  }

  return (
    <section aria-label="Gợi ý gộp">
      <div className="admin-toolbar identity-toolbar">
        <div className="promo-chips" role="group" aria-label="Lọc theo trạng thái">
          {VIEWS.map((v) => (
            <button key={v.value} type="button" className={view === v.value ? 'chip chip-active' : 'chip'}
              aria-pressed={view === v.value} onClick={() => { setView(v.value); setPage(0) }}>{v.label}</button>
          ))}
        </div>
        <label className="sr-only" htmlFor="idn-channel">Sàn</label>
        <select id="idn-channel" value={channel} onChange={(e) => { setChannel(e.target.value as '' | MarketChannel); setPage(0) }}>
          <option value="">Mọi sàn</option>
          <option value="SHOPEE">Shopee</option>
          <option value="TIKTOK">TikTok Shop</option>
        </select>
        <span className="muted toolbar-count" aria-live="polite">{loading ? 'Đang tải…' : data ? `${data.total} gợi ý` : ''}</span>
      </div>
      {status && <p className="notice" role="status">{status}</p>}
      {error && <p className="error" role="alert">{error}</p>}

      <div className="table-wrap">
        <table className={loading && data ? 'product-table is-loading' : 'product-table'} aria-busy={loading}>
          <thead>
            <tr>
              <th>Khách web</th>
              <th>Tài khoản sàn được gợi ý</th>
              <th>Điểm</th>
              <th>Lý do</th>
              <th>Trạng thái</th>
              <th><span className="sr-only">Thao tác</span></th>
            </tr>
          </thead>
          <tbody>
            {data?.items.length === 0 && (
              <tr><td colSpan={6} className="muted">
                {view === 'TO_REVIEW'
                  ? 'Không có gợi ý nào chờ duyệt. Gợi ý được tính khi khách mở trang liên kết, hoặc bấm "Tính gợi ý" ở mục Khách.'
                  : 'Không có gợi ý nào khớp bộ lọc.'}
              </td></tr>
            )}
            {data?.items.map((s) => {
              const st = stateBadge(s)
              const open = openId === s.id
              return (
                <SuggestionRows key={s.id} s={s} st={st} open={open} session={session}
                  onToggle={() => setOpenId(open ? null : s.id)} onDone={done} onOpenCustomer={onOpenCustomer} />
              )
            })}
          </tbody>
        </table>
      </div>
      {data && totalPages > 1 && (
        <nav className="pager" aria-label="Phân trang">
          <button type="button" className="btn btn-sm" disabled={page === 0} onClick={() => setPage(page - 1)}>‹ Trước</button>
          <span>Trang {page + 1}/{totalPages}</span>
          <button type="button" className="btn btn-sm" disabled={page + 1 >= totalPages} onClick={() => setPage(page + 1)}>Sau ›</button>
        </nav>
      )}
    </section>
  )
}

interface SuggestionRowsProps {
  s: SuggestionRow
  st: { label: string; badge: string }
  open: boolean
  session: Session
  onToggle: () => void
  onDone: (message: string) => void
  onOpenCustomer: (id: number) => void
}

function SuggestionRows({ s, st, open, session, onToggle, onDone, onOpenCustomer }: SuggestionRowsProps) {
  const who = s.customer.displayName || s.customer.email || `#${s.customer.id}`
  return (
    <>
      <tr>
        <td>
          <button type="button" className="link-button" onClick={() => onOpenCustomer(s.customer.id)}>{who}</button>
          {s.customer.displayName && s.customer.email && <span className="cell-sub">{s.customer.email}</span>}
        </td>
        <td>
          {CHANNEL_LABEL[s.channel]} <code>{s.buyerExternalId}</code>
          <span className="cell-sub">
            {s.orderCount} đơn{s.lastOrderAt ? `, gần nhất ${formatVnDateTime(s.lastOrderAt)}` : ''}
          </span>
        </td>
        <td><strong>{percent(s.score)}</strong></td>
        <td>{reasonText(s.reasons)}</td>
        <td>
          <span className={`badge ${st.badge}`}>{st.label}</span>
          {s.reviewedBy && <span className="cell-sub">bởi {s.reviewedBy}</span>}
        </td>
        <td>
          <button type="button" className="btn btn-sm" aria-expanded={open} onClick={onToggle}>
            {open ? 'Đóng' : 'So sánh'}
          </button>
        </td>
      </tr>
      {open && (
        <tr className="identity-detail-row">
          <td colSpan={6}><SuggestionPanel id={s.id} session={session} onDone={onDone} /></td>
        </tr>
      )}
    </>
  )
}

function SuggestionPanel({ id, session, onDone }: { id: number; session: Session; onDone: (m: string) => void }) {
  const [detail, setDetail] = useState<SuggestionDetail | null>(null)
  const [note, setNote] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const { token, fail } = session

  useEffect(() => {
    let current = true
    getSuggestion(token, id).then((d) => { if (current) setDetail(d) }).catch((e) => { if (current) setError(fail(e)) })
    return () => { current = false }
  }, [token, id, fail])

  async function act(approve: boolean) {
    setBusy(true)
    setError(null)
    try {
      const saved = approve ? await approveSuggestion(token, id, note) : await rejectSuggestion(token, id, note)
      onDone(approve
        ? `Đã duyệt gợi ý ${CHANNEL_LABEL[saved.channel]} cho ${saved.customer.email ?? 'khách'}. Khách sẽ thấy "shop đã kiểm tra" và vẫn phải tự xác nhận.`
        : `Đã bác gợi ý ${CHANNEL_LABEL[saved.channel]} cho ${saved.customer.email ?? 'khách'}. Khách sẽ không thấy gợi ý này nữa.`)
    } catch (e) {
      setError(fail(e))
    } finally {
      setBusy(false)
    }
  }

  if (!detail) return error ? <p className="error" role="alert">{error}</p> : <p className="muted">Đang tải…</p>
  const s = detail.suggestion
  const canReview = s.status === 'PENDING' && s.review === null
  return (
    <div className="identity-compare">
      <div className="identity-compare-grid">
        <div>
          <h3>Khách {s.customer.email ?? `#${s.customer.id}`}</h3>
          <p className="muted">Hồ sơ web và các tài khoản sàn khách đã liên kết (hub so với từng hồ sơ, lấy điểm cao nhất).</p>
          {detail.customerSide.length === 0 && <p className="muted">Không có hồ sơ.</p>}
          {detail.customerSide.map((p, i) => <ProfileCard key={i} p={p} />)}
        </div>
        <div>
          <h3>Tài khoản được gợi ý</h3>
          <p className="muted">Lấy từ người nhận của các đơn sàn, SĐT đã che.</p>
          {detail.buyerSide ? <ProfileCard p={detail.buyerSide} /> : <p className="muted">Người mua không còn đơn nào trên hub.</p>}
        </div>
      </div>
      {canReview ? (
        <div className="identity-actions">
          <label htmlFor={`note-${id}`}>Ghi chú (lưu vào nhật ký)</label>
          <input id={`note-${id}`} type="text" maxLength={500} value={note} onChange={(e) => setNote(e.target.value)}
            placeholder="Vd. cùng tên, cùng quận, mua cùng sản phẩm" />
          <div className="row-actions">
            <button type="button" className="btn btn-sm btn-primary" disabled={busy} onClick={() => act(true)}>Duyệt gộp</button>
            <button type="button" className="btn btn-sm" disabled={busy} onClick={() => act(false)}>Bác, khác người</button>
          </div>
        </div>
      ) : (
        <p className="muted">Gợi ý đã có quyết định nên không duyệt hay bác được nữa.</p>
      )}
      {error && <p className="error" role="alert">{error}</p>}
    </div>
  )
}

function ProfileCard({ p }: { p: ProfileView }) {
  const place = [p.district, p.province].filter(Boolean).join(', ')
  return (
    <dl className="identity-profile">
      <dt>Nguồn</dt><dd>{CHANNEL_LABEL[p.channel]}{p.externalId && <> <code>{p.externalId}</code></>}</dd>
      <dt>Họ tên</dt><dd>{p.name ?? '—'}</dd>
      <dt>SĐT</dt><dd>{p.phone ?? '—'}</dd>
      {p.email && <><dt>Email</dt><dd>{p.email}</dd></>}
      <dt>Khu vực</dt><dd>{place || '—'}</dd>
      <dt>Đã mua</dt><dd>{p.skus.length ? p.skus.join(', ') : '—'}</dd>
    </dl>
  )
}

// ---------- Khách ----------

interface CustomersProps {
  session: Session
  customerId: number | null
  onOpenCustomer: (id: number) => void
}

function CustomersTab({ session, customerId, onOpenCustomer }: CustomersProps) {
  const [q, setQ] = useState('')
  const [results, setResults] = useState<CustomerSummary[] | null>(null)
  const [error, setError] = useState<string | null>(null)
  const { token, fail } = session

  async function search(e: FormEvent) {
    e.preventDefault()
    setError(null)
    try {
      setResults(await searchCustomers(token, q))
    } catch (err) {
      setError(fail(err))
    }
  }

  return (
    <section aria-label="Khách và liên kết">
      <form className="admin-toolbar identity-toolbar" onSubmit={search} role="search">
        <label className="sr-only" htmlFor="idn-q">Tìm khách</label>
        <input id="idn-q" type="search" value={q} onChange={(e) => setQ(e.target.value)} placeholder="Email, tên hoặc mã khách" />
        <button type="submit" className="btn btn-sm">Tìm</button>
      </form>
      {error && <p className="error" role="alert">{error}</p>}
      {results && (
        <ul className="identity-results">
          {results.length === 0 && <li className="muted">Không tìm thấy khách nào.</li>}
          {results.map((c) => (
            <li key={c.id}>
              <button type="button" className={c.id === customerId ? 'chip chip-active' : 'chip'} onClick={() => onOpenCustomer(c.id)}>
                {c.email ?? c.displayName ?? `#${c.id}`}
              </button>
              <span className="muted"> {c.linkedIdentities} tài khoản sàn · {c.pendingSuggestions} gợi ý chờ</span>
            </li>
          ))}
        </ul>
      )}
      {customerId ? <CustomerPanel key={customerId} id={customerId} session={session} />
        : <p className="muted">Tìm một khách để xem các tài khoản đã liên kết và tách liên kết sai.</p>}
    </section>
  )
}

function CustomerPanel({ id, session }: { id: number; session: Session }) {
  const [detail, setDetail] = useState<CustomerDetail | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [status, setStatus] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const [unlinking, setUnlinking] = useState<{ id: number; note: string } | null>(null)
  const { token, fail } = session

  useEffect(() => {
    let current = true
    getCustomer(token, id).then((d) => { if (current) setDetail(d) }).catch((e) => { if (current) setError(fail(e)) })
    return () => { current = false }
  }, [token, id, fail])

  async function run(action: () => Promise<void>) {
    setBusy(true)
    setError(null)
    setStatus(null)
    try {
      await action()
    } catch (e) {
      setError(fail(e))
    } finally {
      setBusy(false)
    }
  }

  const scan = () => run(async () => {
    const d = await scanCustomer(token, id)
    setDetail(d)
    setStatus(`Đã tính lại gợi ý: ${d.suggestions.filter((s) => s.status === 'PENDING' && s.review !== 'REJECTED').length} gợi ý đang chờ.`)
  })

  const unlink = (identityId: number, note: string) => run(async () => {
    const audit = await unlinkIdentity(token, identityId, note)
    setUnlinking(null)
    setDetail(await getCustomer(token, id))
    setStatus(`Đã tách ${CHANNEL_LABEL[audit.channel]} ${audit.buyerExternalId} khỏi khách. Hội thoại và đơn của tài khoản đó không còn tính cho khách này; hub sẽ không gợi ý lại cặp này.`)
  })

  if (!detail) return error ? <p className="error" role="alert">{error}</p> : <p className="muted">Đang tải…</p>
  const c = detail.customer
  return (
    <div className="identity-customer">
      <div className="admin-header">
        <h2>{c.email ?? c.displayName ?? `Khách #${c.id}`}</h2>
        <button type="button" className="btn btn-sm" disabled={busy} onClick={scan}>Tính gợi ý</button>
      </div>
      <p className="muted">
        Mã khách #{c.id} · tạo lúc {formatVnDateTime(c.createdAt)} ·{' '}
        <Link to={`/admin/conversations?customer=${c.id}`}>Xem hội thoại mọi kênh</Link>
      </p>
      {status && <p className="notice" role="status">{status}</p>}
      {error && <p className="error" role="alert">{error}</p>}

      <h3>Tài khoản đã liên kết</h3>
      <div className="table-wrap">
        <table className="product-table">
          <thead>
            <tr><th>Kênh</th><th>Mã trên kênh</th><th>Cách liên kết</th><th>Đơn / hội thoại</th><th><span className="sr-only">Thao tác</span></th></tr>
          </thead>
          <tbody>
            {detail.identities.length === 0 && <tr><td colSpan={5} className="muted">Chưa liên kết tài khoản nào.</td></tr>}
            {detail.identities.map((i) => (
              <tr key={i.id}>
                <td>{CHANNEL_LABEL[i.channel]}</td>
                <td><code>{i.externalId}</code></td>
                <td>
                  {i.linkedBy ? LINKED_BY_LABEL[i.linkedBy] ?? i.linkedBy : '—'}
                  {i.confidence !== null && i.linkedBy === 'PROBABILISTIC_CONFIRMED' && <span className="cell-sub">điểm {percent(i.confidence)}</span>}
                  {i.consentAt && <span className="cell-sub">đồng ý lúc {formatVnDateTime(i.consentAt)}</span>}
                </td>
                <td>{i.channel === 'WEB' ? '—' : `${i.orderCount} đơn · ${i.conversationCount} hội thoại`}</td>
                <td>
                  {i.channel === 'WEB' ? <span className="muted">Tài khoản chính</span> : unlinking?.id === i.id ? (
                    <div className="identity-unlink">
                      <label htmlFor={`unlink-${i.id}`}>Lý do tách (lưu vào nhật ký)</label>
                      <input id={`unlink-${i.id}`} type="text" maxLength={500} value={unlinking.note}
                        onChange={(e) => setUnlinking({ id: i.id, note: e.target.value })} placeholder="Vd. khách báo không phải tài khoản của mình" />
                      <div className="row-actions">
                        <button type="button" className="btn btn-sm btn-danger" disabled={busy} onClick={() => unlink(i.id, unlinking.note)}>
                          {busy ? 'Đang tách…' : 'Tách liên kết'}
                        </button>
                        <button type="button" className="btn btn-sm" onClick={() => setUnlinking(null)}>Thôi</button>
                      </div>
                    </div>
                  ) : (
                    <button type="button" className="btn btn-sm" onClick={() => setUnlinking({ id: i.id, note: '' })}>Tách…</button>
                  )}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      <InterestList session={session} customerId={id} />

      <h3>Gợi ý của khách</h3>
      {detail.suggestions.length === 0 ? <p className="muted">Chưa có gợi ý nào. Bấm "Tính gợi ý" để hub tính ngay.</p> : (
        <ul className="identity-suggestion-list">
          {detail.suggestions.map((s) => {
            const st = stateBadge(s)
            return (
              <li key={s.id}>
                {CHANNEL_LABEL[s.channel]} <code>{s.buyerExternalId}</code> · {percent(s.score)} · {reasonText(s.reasons)}{' '}
                <span className={`badge ${st.badge}`}>{st.label}</span>
              </li>
            )
          })}
        </ul>
      )}
      <h3>Nhật ký của khách</h3>
      <AuditTable session={session} customerId={id} />
    </div>
  )
}

// ---------- Sản phẩm quan tâm (T-59.2) ----------

const INTEREST_KIND: Record<InterestRow['kind'], string> = { ASKED: 'hỏi', ORDERED: 'bot lên đơn' }

/** Món khách hỏi / đặt gần đây ở mọi kênh: kênh này nhớ được món khách hỏi ở kênh kia. Lỗi tải thì ẩn khối, không chặn trang. */
function InterestList({ session, customerId }: { session: Session; customerId: number }) {
  const [rows, setRows] = useState<InterestRow[] | null>(null)
  const { token } = session

  useEffect(() => {
    let current = true
    getInterests(token, customerId)
      .then((r) => { if (current) setRows(r.interests) })
      .catch(() => { if (current) setRows([]) })
    return () => { current = false }
  }, [token, customerId])

  return (
    <>
      <h3>Sản phẩm quan tâm gần đây</h3>
      {rows === null ? <p className="muted">Đang tải…</p> : rows.length === 0
        ? <p className="muted">Chưa có. Khi khách đã liên kết hỏi về đúng 1 sản phẩm ở bất kỳ kênh nào, hub ghi lại ở đây.</p>
        : (
          <ul className="identity-suggestion-list">
            {rows.map((r) => (
              <li key={r.sku}>
                <code>{r.sku}</code> {r.name ?? <span className="muted">(đã ẩn)</span>} · {CHANNEL_LABEL[r.channel]} ·{' '}
                {INTEREST_KIND[r.kind]} lúc {formatVnDateTime(r.at)}
              </li>
            ))}
          </ul>
        )}
    </>
  )
}

// ---------- Nhật ký ----------

function AuditTab({ session, onOpenCustomer }: { session: Session; onOpenCustomer: (id: number) => void }) {
  return <section aria-label="Nhật ký"><AuditTable session={session} onOpenCustomer={onOpenCustomer} /></section>
}

function AuditTable({ session, customerId, onOpenCustomer }: { session: Session; customerId?: number; onOpenCustomer?: (id: number) => void }) {
  const [page, setPage] = useState(0)
  const [data, setData] = useState<Page<AuditRow> | null>(null)
  const [error, setError] = useState<string | null>(null)
  const { token, fail } = session

  useEffect(() => {
    let current = true
    listAudit(token, page, customerId).then((p) => { if (current) setData(p) }).catch((e) => { if (current) setError(fail(e)) })
    return () => { current = false }
  }, [token, page, customerId, fail])

  const totalPages = data ? Math.max(1, Math.ceil(data.total / data.size)) : 1
  return (
    <>
      {error && <p className="error" role="alert">{error}</p>}
      <div className="table-wrap">
        <table className="product-table">
          <thead>
            <tr><th>Lúc</th><th>Người làm</th><th>Thao tác</th><th>Khách</th><th>Tài khoản sàn</th><th>Ghi chú</th></tr>
          </thead>
          <tbody>
            {data?.items.length === 0 && <tr><td colSpan={6} className="muted">Chưa có thao tác nào.</td></tr>}
            {data?.items.map((a) => (
              <tr key={a.id}>
                <td>{formatVnDateTime(a.createdAt)}</td>
                <td>{a.actor}</td>
                <td>{ACTION_LABEL[a.action]}</td>
                <td>
                  {a.customerId === null ? <span className="muted">Khách đã xoá</span>
                    : onOpenCustomer ? <button type="button" className="link-button" onClick={() => onOpenCustomer(a.customerId!)}>{a.customerEmail ?? `#${a.customerId}`}</button>
                      : a.customerEmail ?? `#${a.customerId}`}
                </td>
                <td>{CHANNEL_LABEL[a.channel]} <code>{a.buyerExternalId}</code></td>
                <td>{a.note ?? <span className="muted">—</span>}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {data && totalPages > 1 && (
        <nav className="pager" aria-label="Phân trang nhật ký">
          <button type="button" className="btn btn-sm" disabled={page === 0} onClick={() => setPage(page - 1)}>‹ Trước</button>
          <span>Trang {page + 1}/{totalPages}</span>
          <button type="button" className="btn btn-sm" disabled={page + 1 >= totalPages} onClick={() => setPage(page + 1)}>Sau ›</button>
        </nav>
      )}
    </>
  )
}
