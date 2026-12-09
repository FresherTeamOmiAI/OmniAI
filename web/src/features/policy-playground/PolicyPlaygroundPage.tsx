import { useState } from 'react'
import { ApiError } from '../../shared/lib/http'
import type { BotReply, ChannelType } from '../../shared/types'
import { LoginForm, loadToken, saveToken } from '../product-admin'
import { simulate } from './api'

const CHANNELS: ChannelType[] = ['WEB', 'SHOPEE', 'TIKTOK']

// Admin > Thử luật kênh. Owner: HungDQ (policy) + TuTM (admin). Từ T-24.3 cần đăng nhập admin như các màn /admin/* khác.
export function PolicyPlaygroundPage() {
  const [token, setToken] = useState<string | null>(loadToken)
  const [notice, setNotice] = useState<string | null>(null)
  const login = (t: string) => {
    saveToken(t)
    setNotice(null)
    setToken(t)
  }
  if (!token) {
    return (
      <main id="main" tabIndex={-1} className="admin policy">
        <LoginForm notice={notice} onLogin={login} />
      </main>
    )
  }
  const expire = () => {
    saveToken(null)
    setNotice('Phiên đăng nhập admin đã hết, bạn đăng nhập lại nhé.')
    setToken(null)
  }
  return <Playground token={token} onUnauthorized={expire} />
}

function Playground({ token, onUnauthorized }: { token: string; onUnauthorized: () => void }) {
  const [text, setText] = useState('Web shop có rẻ hơn không? cho mình xin link')
  const [results, setResults] = useState<BotReply[]>([])
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)

  const run = async (event: React.FormEvent) => {
    event.preventDefault()
    setBusy(true)
    try {
      setResults(await Promise.all(CHANNELS.map((c) => simulate(token, c, text))))
      setError(null)
    } catch (e) {
      if (e instanceof ApiError && e.status === 401) {
        onUnauthorized()
        return
      }
      setError((e as Error).message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <main id="main" tabIndex={-1} className="admin policy">
      <header className="page-head">
        <h1>Thử luật kênh</h1>
        <p className="page-lead">
          Cùng một câu hỏi gửi vào {CHANNELS.length} kênh. Cột "AI trả lời" là câu gốc, cột "Khách nhận" là câu sau khi qua luật của kênh.
        </p>
      </header>
      <form className="sim-form" onSubmit={run}>
        <label htmlFor="sim-text">Câu hỏi của khách</label>
        <input id="sim-text" value={text} onChange={(e) => setText(e.target.value)} />
        <button type="submit" className="btn btn-primary" disabled={busy}>
          {busy ? 'Đang gửi…' : `Gửi vào ${CHANNELS.length} kênh`}
        </button>
      </form>
      {error && <p className="error" role="alert">{error}</p>}
      {results.length > 0 && (
        <div className={busy ? 'table-wrap is-loading' : 'table-wrap'} aria-busy={busy}>
          <table>
            <thead>
              <tr>
                <th>Kênh</th>
                <th>AI trả lời</th>
                <th>Khách nhận</th>
                <th>Luật kích hoạt</th>
              </tr>
            </thead>
            <tbody>
              {results.map((r) => (
                <tr key={r.channel} className={r.blocked ? 'row-blocked' : undefined}>
                  <td className="policy-channel">{r.channel}</td>
                  <td>{r.rawText}</td>
                  <td>
                    <div className="policy-final">
                      {r.blocked && <span className="badge badge-warn">Bị chặn</span>}
                      <span>{r.finalText}</span>
                    </div>
                  </td>
                  <td>{r.violations.length === 0 ? '—' : r.violations.map((v) => `${v.ruleId} (${v.action})`).join(', ')}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </main>
  )
}
