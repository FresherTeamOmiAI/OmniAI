import { useCallback, useEffect, useState, type FormEvent } from 'react'
import { Link, useSearchParams } from 'react-router'
import { ApiError } from '../../shared/lib/http'
import type { ChannelType, Page, PolicyViolation } from '../../shared/types'
import { LoginForm, loadToken, saveToken } from '../product-admin'
import {
  LIST_SIZE, MESSAGE_SIZE, claimConversation, listConversations, listMessages, listQueue, releaseConversation, replyAsAgent,
} from './api'
import type { ConversationView, HandoffReason, InboxFilter, MessageView } from './types'

const CHANNELS: { code: ChannelType; label: string }[] = [
  { code: 'WEB', label: 'Web' },
  { code: 'SHOPEE', label: 'Shopee' },
  { code: 'TIKTOK', label: 'TikTok Shop' },
]
const ACTION_LABEL: Record<PolicyViolation['action'], string> = { BLOCK: 'chặn', REDACT: 'che', REPLACE: 'thay' }

const REASON_LABEL: Record<HandoffReason, string> = {
  BRAIN_ERROR: 'bot lỗi',
  CUSTOMER_REQUEST: 'khách xin gặp người',
  DELIVERY_FAILED: 'gửi tin lỗi',
  ADMIN: 'admin chủ động nhận',
}
// Đang có nhân viên lo hội thoại: tải lại tin mỗi 5 s để thấy tin mới của khách.
const LIVE_REFRESH_MS = 5000

const channelLabel = (code: ChannelType) => CHANNELS.find((c) => c.code === code)?.label ?? code
const formatTime = (iso: string) =>
  new Date(iso).toLocaleString('vi-VN', { timeZone: 'Asia/Ho_Chi_Minh', dateStyle: 'short', timeStyle: 'short' })

function readFilter(params: URLSearchParams): InboxFilter {
  const channel = params.get('channel')
  const customer = Number(params.get('customer'))
  return {
    channel: CHANNELS.some((c) => c.code === channel) ? (channel as ChannelType) : '',
    from: params.get('from') ?? '',
    to: params.get('to') ?? '',
    hasViolation: params.get('violation') === '1',
    handoff: params.get('handoff') === '1',
    customerId: Number.isInteger(customer) && customer > 0 ? customer : null,
    queue: params.get('view') === 'queue',
    page: Math.max(0, Number(params.get('page')) || 0),
  }
}

function toParams(filter: InboxFilter, selectedId: number | null): URLSearchParams {
  const p = new URLSearchParams()
  if (filter.customerId != null) p.set('customer', String(filter.customerId))
  if (filter.channel) p.set('channel', filter.channel)
  if (filter.from) p.set('from', filter.from)
  if (filter.to) p.set('to', filter.to)
  if (filter.hasViolation) p.set('violation', '1')
  if (filter.handoff) p.set('handoff', '1')
  if (filter.queue) p.set('view', 'queue')
  if (filter.page) p.set('page', String(filter.page))
  if (selectedId) p.set('id', String(selectedId))
  return p
}

// Admin > Hội thoại (US-14): danh sách hội thoại mọi kênh + chi tiết từng tin, thấy chỗ policy can thiệp. Owner: TuTM.
export function ConversationInboxPage() {
  const [token, setToken] = useState<string | null>(loadToken)
  const [loginNotice, setLoginNotice] = useState<string | null>(null)

  const login = (t: string) => {
    saveToken(t)
    setLoginNotice(null)
    setToken(t)
  }
  const logout = useCallback((notice: string | null = null) => {
    saveToken(null)
    setLoginNotice(notice)
    setToken(null)
  }, [])
  const onLogout = useCallback(() => logout(), [logout])
  const onUnauthorized = useCallback(() => logout('Phiên đăng nhập không còn hợp lệ, hãy đăng nhập lại.'), [logout])

  return (
    <main id="main" tabIndex={-1} className="admin">
      {token ? (
        <Inbox token={token} onLogout={onLogout} onUnauthorized={onUnauthorized} />
      ) : (
        <LoginForm notice={loginNotice} onLogin={login} />
      )}
    </main>
  )
}

interface InboxProps {
  token: string
  onLogout: () => void
  onUnauthorized: () => void
}

function Inbox({ token, onLogout, onUnauthorized }: InboxProps) {
  const [params, setParams] = useSearchParams()
  const filter = readFilter(params)
  const selectedId = Number(params.get('id')) || null
  const [result, setResult] = useState<{ key: string; page: Page<ConversationView> | null } | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [reload, setReload] = useState(0)

  // Khoá chỉ gồm bộ lọc (không gồm id đang xem) để chọn hội thoại không tải lại danh sách.
  const query = toParams(filter, null).toString()
  const key = `${query}#${reload}`
  const loading = result?.key !== key
  const data = result?.page ?? null

  const fail = useCallback((e: unknown) => {
    if (e instanceof ApiError && e.status === 401) return onUnauthorized()
    setError((e as Error).message)
  }, [onUnauthorized])

  useEffect(() => {
    let current = true
    const f = readFilter(new URLSearchParams(query))
    ;(f.queue ? listQueue(token, f.page) : listConversations(token, f))
      .then((page) => {
        if (!current) return
        setResult({ key, page })
        setError(null)
      })
      .catch((e) => {
        if (!current) return
        setResult((r) => ({ key, page: r?.page ?? null }))
        fail(e)
      })
    return () => {
      current = false
    }
  }, [token, query, key, fail])

  const update = (change: Partial<InboxFilter>, keepSelection = false) =>
    setParams(toParams({ ...filter, page: 0, ...change }, keepSelection ? selectedId : null))
  const select = (id: number | null) => setParams(toParams(filter, id))
  const filtered = !filter.queue && Boolean(filter.channel || filter.from || filter.to || filter.hasViolation || filter.handoff
    || filter.customerId != null)
  const refresh = useCallback(() => setReload((n) => n + 1), [])
  const totalPages = data ? Math.max(1, Math.ceil(data.total / LIST_SIZE)) : 1
  const selected = data?.items.find((c) => c.id === selectedId) ?? null

  return (
    <>
      <div className="admin-header">
        <h1>Hội thoại</h1>
        <button type="button" className="btn" onClick={refresh}>Tải lại</button>
        <button type="button" className="btn" onClick={onLogout}>Đăng xuất</button>
      </div>
      <p className="admin-intro">
        Hội thoại của mọi kênh, mới nhất trước. Mở 1 hội thoại để so câu gốc của AI với câu khách thực nhận: câu bị chặn tô đỏ, câu bị sửa theo luật tô vàng.
        Bot lỗi hoặc khách xin gặp người thì hội thoại vào <b>Hàng chờ nhân viên</b>: bot ngừng trả lời, bạn nhận rồi trả lời thay bot trên đúng kênh.
      </p>

      <div className="inbox-tabs" role="tablist" aria-label="Chế độ xem">
        <button type="button" role="tab" aria-selected={!filter.queue} className={filter.queue ? 'chip' : 'chip chip-active'} onClick={() => setParams(toParams({ ...filter, queue: false, page: 0 }, null))}>
          Tất cả hội thoại
        </button>
        <button type="button" role="tab" aria-selected={filter.queue} className={filter.queue ? 'chip chip-active' : 'chip'} onClick={() => setParams(toParams({ ...readFilter(new URLSearchParams()), queue: true }, null))}>
          Hàng chờ nhân viên{filter.queue && data ? ` (${data.total})` : ''}
        </button>
      </div>

      {!filter.queue && <form className="admin-toolbar inbox-filters" onSubmit={(e) => e.preventDefault()} aria-label="Lọc hội thoại">
        <div className="inbox-chips" role="group" aria-label="Kênh">
          <button type="button" className={filter.channel ? 'chip' : 'chip chip-active'} aria-pressed={!filter.channel} onClick={() => update({ channel: '' })}>
            Mọi kênh
          </button>
          {CHANNELS.map((c) => (
            <button key={c.code} type="button" className={filter.channel === c.code ? 'chip chip-active' : 'chip'} aria-pressed={filter.channel === c.code} onClick={() => update({ channel: c.code })}>
              {c.label}
            </button>
          ))}
        </div>
        <label className="inbox-date">
          Từ ngày
          <input type="date" value={filter.from} max={filter.to || undefined} onChange={(e) => update({ from: e.target.value })} />
        </label>
        <label className="inbox-date">
          Đến ngày
          <input type="date" value={filter.to} min={filter.from || undefined} onChange={(e) => update({ to: e.target.value })} />
        </label>
        <label className="check">
          <input type="checkbox" checked={filter.hasViolation} onChange={(e) => update({ hasViolation: e.target.checked })} />
          Có vi phạm
        </label>
        <label className="check">
          <input type="checkbox" checked={filter.handoff} onChange={(e) => update({ handoff: e.target.checked })} />
          Cần nhân viên
        </label>
        {filter.customerId != null && (
          <span className="chip chip-active">
            Khách #{filter.customerId} (mọi kênh)
            <button type="button" className="btn btn-ghost btn-sm" aria-label="Bỏ lọc theo khách" onClick={() => update({ customerId: null })}>×</button>
          </span>
        )}
        {filtered && <button type="button" className="btn btn-ghost btn-sm" onClick={() => setParams(new URLSearchParams())}>Bỏ lọc</button>}
        <span className="muted toolbar-count" aria-live="polite">{loading ? 'Đang tải…' : data ? `${data.total} hội thoại` : ''}</span>
      </form>}

      {error && <p className="state state-error" role="alert">{error}</p>}

      <div className={selectedId ? 'inbox inbox-open' : 'inbox'}>
        <section className="inbox-list" aria-label="Danh sách hội thoại" aria-busy={loading}>
          {!data && loading && (
            <div className="inbox-skeleton" aria-hidden="true">
              {[0, 1, 2, 3].map((i) => <div key={i} className="skeleton skeleton-line" />)}
            </div>
          )}
          {data?.items.length === 0 && (
            <div className="state">
              <p>{filter.queue ? 'Không có hội thoại nào đang chờ nhân viên.' : 'Không có hội thoại nào khớp.'}</p>
              {filtered && <button type="button" className="btn btn-sm" onClick={() => setParams(new URLSearchParams())}>Bỏ lọc</button>}
            </div>
          )}
          {data && data.items.length > 0 && (
            <ul className={loading ? 'inbox-items is-loading' : 'inbox-items'}>
              {data.items.map((c) => (
                <li key={c.id}>
                  <button type="button" className={c.id === selectedId ? 'inbox-item inbox-item-active' : 'inbox-item'} aria-current={c.id === selectedId ? 'true' : undefined} onClick={() => select(c.id)}>
                    <span className="inbox-item-top">
                      <span className={`channel-tag channel-${c.channel.toLowerCase()}`}>{channelLabel(c.channel)}</span>
                      <time dateTime={c.lastMessageAt}>{formatTime(c.lastMessageAt)}</time>
                    </span>
                    <span className="inbox-item-user">{c.channelUserId}</span>
                    <span className="inbox-item-text">{c.lastText ?? 'Chưa có tin'}</span>
                    <span className="inbox-item-badges">
                      <span className="muted">{c.messageCount} tin</span>
                      {c.flaggedCount > 0 && <span className="badge badge-warn">{c.flaggedCount} câu bị can thiệp</span>}
                      <HandoffBadge conversation={c} />
                      {c.handoffStatus === 'NONE' && c.handoffCount > 0 && <span className="badge badge-danger">{c.handoffCount} cần nhân viên</span>}
                    </span>
                  </button>
                </li>
              ))}
            </ul>
          )}
          {data && totalPages > 1 && (
            <nav className="pager" aria-label="Phân trang hội thoại">
              <button type="button" className="btn btn-sm" disabled={filter.page === 0} onClick={() => update({ page: filter.page - 1 }, true)}>‹ Trước</button>
              <span>Trang {filter.page + 1}/{totalPages}</span>
              <button type="button" className="btn btn-sm" disabled={filter.page + 1 >= totalPages} onClick={() => update({ page: filter.page + 1 }, true)}>Sau ›</button>
            </nav>
          )}
        </section>

        <section className="inbox-detail" aria-label="Chi tiết hội thoại">
          {selectedId ? (
            <ConversationDetail key={`${selectedId}#${reload}`} token={token} id={selectedId} conversation={selected} onClose={() => select(null)} onError={fail} onChanged={refresh} />
          ) : (
            <div className="state inbox-placeholder"><p>Chọn 1 hội thoại bên trái để xem từng tin.</p></div>
          )}
        </section>
      </div>
    </>
  )
}

interface DetailProps {
  token: string
  id: number
  /** Có khi hội thoại nằm trong trang danh sách đang xem. */
  conversation: ConversationView | null
  onClose: () => void
  onError: (e: unknown) => void
  /** Sau khi nhận / trả / trả lời: tải lại danh sách và chi tiết. */
  onChanged: () => void
}

function HandoffBadge({ conversation: c }: { conversation: ConversationView }) {
  if (c.handoffStatus === 'WAITING') return <span className="badge badge-danger">Chờ nhân viên{c.handoffReason ? ` · ${REASON_LABEL[c.handoffReason]}` : ''}</span>
  if (c.handoffStatus === 'ASSIGNED') return <span className="badge badge-warn">{c.assignedTo} đang trả lời</span>
  return null
}

function ConversationDetail({ token, id, conversation, onClose, onError, onChanged }: DetailProps) {
  const [page, setPage] = useState(0)
  const [result, setResult] = useState<{ page: number; data: Page<MessageView> | null; notFound: boolean } | null>(null)
  const [tick, setTick] = useState(0)
  const loading = result?.page !== page
  const live = conversation != null && conversation.handoffStatus !== 'NONE'

  // Đang chuyển nhân viên: tự tải lại tin để thấy khách nhắn thêm.
  useEffect(() => {
    if (!live) return
    const timer = window.setInterval(() => setTick((t) => t + 1), LIVE_REFRESH_MS)
    return () => window.clearInterval(timer)
  }, [live])

  useEffect(() => {
    let current = true
    listMessages(token, id, page)
      .then((data) => current && setResult({ page, data, notFound: false }))
      .catch((e) => {
        if (!current) return
        if (e instanceof ApiError && e.status === 404) return setResult({ page, data: null, notFound: true })
        setResult((r) => ({ page, data: r?.data ?? null, notFound: false }))
        onError(e)
      })
    return () => {
      current = false
    }
  }, [token, id, page, onError, tick])

  const data = result?.data ?? null
  const totalPages = data ? Math.max(1, Math.ceil(data.total / MESSAGE_SIZE)) : 1

  return (
    <article className="thread" aria-busy={loading}>
      <header className="thread-head">
        <button type="button" className="btn btn-sm inbox-back" onClick={onClose}>‹ Danh sách</button>
        <div>
          <h2>{conversation ? `${channelLabel(conversation.channel)} · ${conversation.channelUserId}` : `Hội thoại #${id}`}</h2>
          {conversation && (
            <p className="muted thread-meta">
              <code>{conversation.conversationId}</code> · bắt đầu {formatTime(conversation.startedAt)}
              {conversation.customerId != null && (
                <>
                  {' · '}
                  <Link to={`/admin/conversations?customer=${conversation.customerId}`} title="Xem hội thoại của khách này ở mọi kênh">
                    khách #{conversation.customerId}
                  </Link>
                  {' · '}
                  <Link to={`/admin/identities?tab=customers&customer=${conversation.customerId}`}>danh tính</Link>
                </>
              )}
            </p>
          )}
        </div>
      </header>
      {conversation && <HandoffBar token={token} conversation={conversation} onChanged={onChanged} onError={onError} />}
      {result?.notFound && <p className="state state-error" role="alert">Không có hội thoại #{id}.</p>}
      {!data && loading && (
        <div className="inbox-skeleton" aria-hidden="true">
          {[0, 1, 2].map((i) => <div key={i} className="skeleton skeleton-line" />)}
        </div>
      )}
      {data && data.items.length === 0 && <p className="muted">Hội thoại chưa có tin.</p>}
      {data && (
        <ol className={loading ? 'thread-messages is-loading' : 'thread-messages'}>
          {data.items.map((m) => <Message key={m.id} message={m} />)}
        </ol>
      )}
      {data && totalPages > 1 && (
        <nav className="pager" aria-label="Phân trang tin">
          <button type="button" className="btn btn-sm" disabled={page === 0} onClick={() => setPage((p) => p - 1)}>‹ Tin cũ hơn</button>
          <span>Trang {page + 1}/{totalPages}</span>
          <button type="button" className="btn btn-sm" disabled={page + 1 >= totalPages} onClick={() => setPage((p) => p + 1)}>Tin mới hơn ›</button>
        </nav>
      )}
      {conversation && !result?.notFound && <ReplyBox token={token} conversation={conversation} onSent={onChanged} onError={onError} />}
    </article>
  )
}

interface HandoffBarProps {
  token: string
  conversation: ConversationView
  onChanged: () => void
  onError: (e: unknown) => void
}

// Trạng thái chuyển nhân viên + nhận / trả cho bot (US-35, T-35.1).
function HandoffBar({ token, conversation: c, onChanged, onError }: HandoffBarProps) {
  const [busy, setBusy] = useState(false)
  const [notice, setNotice] = useState<string | null>(null)
  const run = (action: () => Promise<unknown>) => {
    setBusy(true)
    setNotice(null)
    action()
      .then(onChanged)
      .catch((e) => {
        if (e instanceof ApiError && e.status === 409) return setNotice(e.message)
        onError(e)
      })
      .finally(() => setBusy(false))
  }
  const status =
    c.handoffStatus === 'WAITING' ? `Đang chờ nhân viên (${c.handoffReason ? REASON_LABEL[c.handoffReason] : 'chưa rõ lý do'}${c.handoffAt ? `, từ ${formatTime(c.handoffAt)}` : ''}). Bot đã ngừng trả lời.`
      : c.handoffStatus === 'ASSIGNED' ? `${c.assignedTo} đang trả lời thay bot. Bot đã ngừng trả lời.`
        : 'Bot đang trả lời hội thoại này.'
  return (
    <div className={`handoff-bar handoff-${c.handoffStatus.toLowerCase()}`} role="status">
      <p>{status}</p>
      <div className="handoff-actions">
        {c.handoffStatus !== 'ASSIGNED' && (
          <button type="button" className="btn btn-primary btn-sm" disabled={busy} onClick={() => run(() => claimConversation(token, c.id))}>
            Nhận hội thoại
          </button>
        )}
        {c.handoffStatus !== 'NONE' && (
          <button type="button" className="btn btn-sm" disabled={busy} onClick={() => run(() => releaseConversation(token, c.id))}>
            Trả cho bot
          </button>
        )}
      </div>
      {notice && <p className="state state-error" role="alert">{notice}</p>}
    </div>
  )
}

interface ReplyBoxProps {
  token: string
  conversation: ConversationView
  onSent: () => void
  onError: (e: unknown) => void
}

// Admin trả lời thay bot trên đúng kênh (US-35, T-35.2). Câu đi qua luật của kênh như câu bot.
function ReplyBox({ token, conversation: c, onSent, onError }: ReplyBoxProps) {
  const [text, setText] = useState('')
  const [busy, setBusy] = useState(false)
  const [problem, setProblem] = useState<{ message: string; violations: PolicyViolation[] } | null>(null)
  const submit = (e: FormEvent) => {
    e.preventDefault()
    if (!text.trim()) return
    setBusy(true)
    setProblem(null)
    replyAsAgent(token, c.id, text.trim())
      .then(() => {
        setText('')
        onSent()
      })
      .catch((err) => {
        if (err instanceof ApiError && [409, 422, 502].includes(err.status)) {
          const violations = (err.problem as { violations?: PolicyViolation[] } | null)?.violations ?? []
          return setProblem({ message: err.message, violations })
        }
        onError(err)
      })
      .finally(() => setBusy(false))
  }
  return (
    <form className="reply-box" onSubmit={submit} aria-label="Trả lời thay bot">
      <label htmlFor={`reply-${c.id}`}>Trả lời khách qua {channelLabel(c.channel)}</label>
      <textarea id={`reply-${c.id}`} rows={3} maxLength={2000} value={text} onChange={(e) => setText(e.target.value)}
        placeholder="Câu trả lời của bạn… (đi qua luật của kênh như câu bot)" />
      {problem && (
        <div className="state state-error" role="alert">
          <p>{problem.message}</p>
          {problem.violations.length > 0 && (
            <ul className="msg-violations">
              {problem.violations.map((v, i) => (
                <li key={i}><code>{v.ruleId}</code>{v.matched && <> · khớp “<mark>{v.matched}</mark>”</>}</li>
              ))}
            </ul>
          )}
        </div>
      )}
      <div className="reply-actions">
        <span className="muted small">{c.handoffStatus === 'ASSIGNED' ? '' : 'Gửi là bạn nhận hội thoại, bot ngừng trả lời.'}</span>
        <button type="submit" className="btn btn-primary" disabled={busy || !text.trim()}>{busy ? 'Đang gửi…' : 'Gửi'}</button>
      </div>
    </form>
  )
}

function Message({ message: m }: { message: MessageView }) {
  if (m.direction === 'IN') {
    return (
      <li className="msg msg-in">
        <span className="msg-who">Khách · <time dateTime={m.createdAt}>{formatTime(m.createdAt)}</time></span>
        <p className="msg-text">{m.text}</p>
      </li>
    )
  }
  const flagged = m.violations.length > 0
  const agent = m.author === 'AGENT'
  const tone = m.blocked ? 'msg-blocked' : flagged ? 'msg-flagged' : agent ? 'msg-agent' : ''
  const changed = m.rawText != null && m.rawText !== m.text
  return (
    <li className={`msg msg-out ${tone}`}>
      <span className="msg-who">{agent ? `Nhân viên ${m.agentName ?? ''}` : 'Bot'} · <time dateTime={m.createdAt}>{formatTime(m.createdAt)}</time></span>
      <span className="msg-badges">
        {m.blocked && <span className="badge badge-danger">Bị chặn, gửi câu thay thế</span>}
        {!m.blocked && flagged && <span className="badge badge-warn">Đã sửa theo luật</span>}
        {m.handoff && <span className="badge badge-danger">Cần nhân viên</span>}
        {m.deliveryStatus === 'FAILED' && <span className="badge badge-danger">Gửi lỗi sau {m.deliveryAttempts} lần</span>}
        {m.deliveryStatus === 'RETRYING' && <span className="badge badge-warn">Đang gửi lại (lần {m.deliveryAttempts})</span>}
      </span>
      <dl className="msg-texts">
        <dt>Khách nhận (finalText)</dt>
        <dd className="msg-text">{m.text}</dd>
        {changed && (
          <>
            <dt>{agent ? 'Câu nhân viên gõ (trước luật kênh)' : 'Câu gốc của AI (rawText)'}</dt>
            <dd className="msg-text msg-raw">{m.rawText}</dd>
          </>
        )}
      </dl>
      {flagged && (
        <ul className="msg-violations" aria-label="Luật đã can thiệp">
          {m.violations.map((v, i) => (
            <li key={i}>
              <code>{v.ruleId}</code> · {ACTION_LABEL[v.action]}
              {v.matched && <> · khớp “<mark>{v.matched}</mark>”</>}
            </li>
          ))}
        </ul>
      )}
    </li>
  )
}
