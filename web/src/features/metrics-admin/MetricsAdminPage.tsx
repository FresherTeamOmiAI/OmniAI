import { useCallback, useEffect, useState } from 'react'
import { useSearchParams } from 'react-router'
import { ApiError } from '../../shared/lib/http'
import { LoginForm, loadToken, saveToken } from '../product-admin'
import { fetchMetrics, type MetricsChannel, type MetricsReport, type MetricsSummary } from './api'
import { ChannelBarChart, P95LineChart } from './charts'
import { CHANNEL_LABEL, CHANNEL_ORDER, formatMs } from './format'

// Admin > Độ trễ & chi phí (US-42, T-42.2): p50/p95 thời gian bot trả lời theo kênh, chi phí LLM / hội thoại.
// Số đo lưu cùng câu bot (T-42.1); chỉ tính câu do AI Brain trả lời. Owner: TuTM.

const TARGET_MS = 5000 // NFR-01: p95 < 5 s
const DAY = 86_400_000

/** yyyy-MM-dd theo giờ Việt Nam. */
function vnDate(offsetDays = 0): string {
  return new Date(Date.now() + 7 * 3_600_000 + offsetDays * DAY).toISOString().slice(0, 10)
}

function datesBetween(from: string, to: string): string[] {
  const out: string[] = []
  for (let t = Date.parse(`${from}T00:00:00Z`); t <= Date.parse(`${to}T00:00:00Z`) && out.length < 100; t += DAY) {
    out.push(new Date(t).toISOString().slice(0, 10))
  }
  return out
}

const vnd = (v: number | null) =>
  v === null ? '—' : `${v.toLocaleString('vi-VN', { maximumFractionDigits: v < 10 ? 2 : 0 })}đ`
const int = (v: number) => v.toLocaleString('vi-VN')

const CHANNELS: { value: '' | MetricsChannel; label: string }[] = [
  { value: '', label: 'Mọi kênh' },
  ...CHANNEL_ORDER.map((c) => ({ value: c, label: CHANNEL_LABEL[c] })),
]

export function MetricsAdminPage() {
  const [token, setToken] = useState<string | null>(loadToken)
  const [notice, setNotice] = useState<string | null>(null)
  const logout = useCallback((message: string | null = null) => {
    saveToken(null)
    setNotice(message)
    setToken(null)
  }, [])
  const login = (t: string) => {
    saveToken(t)
    setNotice(null)
    setToken(t)
  }
  return (
    <main id="main" tabIndex={-1} className="admin">
      {token
        ? <Dashboard token={token} onLogout={() => logout()} onUnauthorized={() => logout('Phiên đăng nhập không còn hợp lệ, hãy đăng nhập lại.')} />
        : <LoginForm notice={notice} onLogin={login} />}
    </main>
  )
}

function Dashboard({ token, onLogout, onUnauthorized }: { token: string; onLogout: () => void; onUnauthorized: () => void }) {
  const [params, setParams] = useSearchParams()
  const to = params.get('to') ?? vnDate()
  const from = params.get('from') ?? vnDate(-6)
  const rawChannel = params.get('channel') ?? ''
  const channel = (CHANNEL_ORDER as string[]).includes(rawChannel) ? rawChannel as MetricsChannel : ''
  const key = `${from}|${to}|${channel}`
  const [result, setResult] = useState<{ key: string; report: MetricsReport | null } | null>(null)
  const [error, setError] = useState<string | null>(null)
  const loading = result?.key !== key
  const report = result?.report ?? null

  useEffect(() => {
    let current = true
    fetchMetrics(token, from, to, channel)
      .then((r) => { if (current) { setResult({ key, report: r }); setError(null) } })
      .catch((e) => {
        if (!current) return
        if (e instanceof ApiError && e.status === 401) return onUnauthorized()
        setResult((r) => ({ key, report: r?.report ?? null }))
        setError((e as Error).message)
      })
    return () => { current = false }
  }, [token, from, to, channel, key, onUnauthorized])

  const update = (patch: Record<string, string>) => {
    const next = new URLSearchParams({ from, to, ...(channel ? { channel } : {}), ...patch })
    if (!next.get('channel')) next.delete('channel')
    setParams(next)
  }
  const lastDays = (n: number) => update({ from: vnDate(-(n - 1)), to: vnDate() })

  return (
    <>
      <div className="admin-header">
        <h1>Độ trễ & chi phí của bot</h1>
        <button type="button" className="btn" onClick={onLogout}>Đăng xuất</button>
      </div>
      <p className="admin-intro">
        Thời gian từ lúc hub nhận tin tới lúc có câu trả lời (gồm gọi AI Brain và kiểm luật kênh, chưa gồm gửi ra sàn), và
        chi phí token LLM. Chỉ tính câu do bot trả lời; câu cố định (mã liên kết, xin gặp nhân viên) và câu của nhân viên không
        tính. Mục tiêu p95 dưới 5 giây.
      </p>

      <div className="admin-toolbar metrics-toolbar" role="group" aria-label="Bộ lọc">
        <div className="promo-chips" role="group" aria-label="Kênh">
          {CHANNELS.map((c) => (
            <button key={c.value} type="button" className={channel === c.value ? 'chip chip-active' : 'chip'}
              aria-pressed={channel === c.value} onClick={() => update({ channel: c.value })}>{c.label}</button>
          ))}
        </div>
        <label>Từ <input type="date" value={from} max={to} onChange={(e) => e.target.value && update({ from: e.target.value })} /></label>
        <label>Đến <input type="date" value={to} min={from} onChange={(e) => e.target.value && update({ to: e.target.value })} /></label>
        <button type="button" className="btn btn-sm" onClick={() => lastDays(7)}>7 ngày</button>
        <button type="button" className="btn btn-sm" onClick={() => lastDays(30)}>30 ngày</button>
        <span className="muted toolbar-count" aria-live="polite">{loading ? 'Đang tải…' : ''}</span>
      </div>
      {error && <p className="error" role="alert">{error}</p>}

      {report && <ReportView report={report} dates={datesBetween(report.from, report.to)} stale={loading} />}
    </>
  )
}

function ReportView({ report, dates, stale }: { report: MetricsReport; dates: string[]; stale: boolean }) {
  const o = report.overall
  if (o.replies === 0) {
    return <p className="notice">Chưa có câu trả lời nào của bot trong khoảng này. Số đo chỉ có từ khi hub chạy bản có V37.</p>
  }
  const byChannel = CHANNEL_ORDER.map((c) => report.byChannel.find((b) => b.channel === c)).filter((b) => b !== undefined)
  const p95Bad = o.p95Ms !== null && o.p95Ms >= TARGET_MS
  return (
    <div className={stale ? 'metrics is-loading' : 'metrics'}>
      <div className="stat-row">
        <Stat label="p95 độ trễ" value={formatMs(o.p95Ms)} sub={p95Bad ? 'Vượt mục tiêu 5 s' : 'Đạt mục tiêu < 5 s'} warn={p95Bad} />
        <Stat label="p50 độ trễ" value={formatMs(o.p50Ms)} sub={`chậm nhất ${formatMs(o.maxMs)}`} />
        <Stat label="Chi phí / hội thoại" value={vnd(o.costPerConversationVnd)}
          sub={report.freeTier ? `free tier · nếu trả phí ≈ ${vnd(o.estimatedCostPerConversationVnd)}` : `tổng ${vnd(o.costVnd)}`} />
        <Stat label="Hội thoại" value={int(o.conversations)} sub={`${int(o.replies)} câu trả lời · ${int(o.llmReplies)} câu gọi LLM`} />
      </div>

      <section className="metrics-panel"><P95LineChart daily={report.daily} dates={dates} target={TARGET_MS} /></section>

      <div className="metrics-grid">
        <section className="metrics-panel">
          <ChannelBarChart title="p95 độ trễ theo kênh" format={formatMs}
            rows={byChannel.map((b) => ({ channel: b.channel, value: b.summary.p95Ms }))} />
        </section>
        <section className="metrics-panel">
          <ChannelBarChart title={report.freeTier ? 'Chi phí ước tính / hội thoại nếu trả phí' : 'Chi phí / hội thoại'} format={vnd}
            note={report.freeTier ? 'Đang dùng free tier nên chi phí thật là 0đ.' : undefined}
            rows={byChannel.map((b) => ({ channel: b.channel, value: report.freeTier ? b.summary.estimatedCostPerConversationVnd : b.summary.costPerConversationVnd }))} />
        </section>
      </div>

      <section className="metrics-panel">
        <h2 className="viz-title">Bảng số liệu theo kênh</h2>
        <div className="table-wrap">
          <table className="product-table">
            <thead>
              <tr><th>Kênh</th><th>Hội thoại</th><th>Câu trả lời</th><th>p50</th><th>p95</th><th>Trung bình</th><th>Token vào / ra</th><th>Chi phí ước tính</th><th>Chi phí / hội thoại</th></tr>
            </thead>
            <tbody>
              {byChannel.map((b) => <SummaryRow key={b.channel} label={CHANNEL_LABEL[b.channel]} s={b.summary} freeTier={report.freeTier} />)}
              {byChannel.length > 1 && <SummaryRow label="Tổng" s={o} freeTier={report.freeTier} strong />}
            </tbody>
          </table>
        </div>
        {report.models.length > 0 && (
          <p className="muted metrics-models">
            Model: {report.models.map((m) => `${m.model} (${int(m.replies)} câu, ${int(m.inputTokens)} / ${int(m.outputTokens)} token, ≈ ${vnd(m.estimatedCostVnd)})`).join('; ')}.
            Giá theo bảng giá cấu hình ở backend (`omniai.metrics`), tỉ giá {int(report.usdVnd)}đ/USD.
          </p>
        )}
      </section>
    </div>
  )
}

function Stat({ label, value, sub, warn }: { label: string; value: string; sub: string; warn?: boolean }) {
  return (
    <div className={warn ? 'stat stat-warn' : 'stat'}>
      <span className="stat-label">{label}</span>
      <strong className="stat-value">{value}</strong>
      <span className="stat-sub">{warn && <span aria-hidden="true">⚠ </span>}{sub}</span>
    </div>
  )
}

function SummaryRow({ label, s, freeTier, strong }: { label: string; s: MetricsSummary; freeTier: boolean; strong?: boolean }) {
  return (
    <tr className={strong ? 'row-total' : undefined}>
      <td>{label}</td>
      <td>{int(s.conversations)}</td>
      <td>{int(s.replies)}</td>
      <td>{formatMs(s.p50Ms)}</td>
      <td>{formatMs(s.p95Ms)}</td>
      <td>{formatMs(s.avgMs)}</td>
      <td>{int(s.inputTokens)} / {int(s.outputTokens)}</td>
      <td>{vnd(s.estimatedCostVnd)}</td>
      <td>{freeTier ? `0đ (≈ ${vnd(s.estimatedCostPerConversationVnd)})` : vnd(s.costPerConversationVnd)}</td>
    </tr>
  )
}
