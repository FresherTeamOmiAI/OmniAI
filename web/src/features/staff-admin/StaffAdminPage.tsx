import { useCallback, useEffect, useState, type FormEvent } from 'react'
import { formatVnDateTime } from '../../shared/lib/format'
import { ApiError } from '../../shared/lib/http'
import { LoginForm, loadToken, saveToken, staffSession, type StaffRole } from '../product-admin'
import { createStaff, listStaff, resetStaffPassword, updateStaff, type StaffView } from './api'

const ROLE_LABEL: Record<StaffRole, string> = { ADMIN: 'ADMIN (mọi màn)', AGENT: 'AGENT (hội thoại, hàng chờ)' }

// Admin > Nhân viên (T-58.6, decisions #105): tài khoản riêng cho từng người, ADMIN / AGENT, khoá, đặt lại mật khẩu.
export function StaffAdminPage() {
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
        ? <StaffTable token={token} onLogout={() => logout()} onUnauthorized={() => logout('Phiên đăng nhập không còn hợp lệ, hãy đăng nhập lại.')} />
        : <LoginForm notice={notice} onLogin={login} />}
    </main>
  )
}

function StaffTable({ token, onLogout, onUnauthorized }: { token: string; onLogout: () => void; onUnauthorized: () => void }) {
  const me = staffSession(token)
  const [rows, setRows] = useState<StaffView[] | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [status, setStatus] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const [reload, setReload] = useState(0)
  const [form, setForm] = useState({ username: '', password: '', role: 'AGENT' as StaffRole })
  const [resetting, setResetting] = useState<{ id: number; password: string } | null>(null)

  const fail = useCallback((e: unknown) => {
    if (e instanceof ApiError && e.status === 401) return onUnauthorized()
    setError((e as Error).message)
  }, [onUnauthorized])

  useEffect(() => {
    let current = true
    listStaff(token).then((r) => { if (current) setRows(r) }).catch((e) => { if (current) fail(e) })
    return () => { current = false }
  }, [token, reload, fail])

  async function run(action: () => Promise<string>) {
    setBusy(true)
    setError(null)
    setStatus(null)
    try {
      setStatus(await action())
      setReload((n) => n + 1)
    } catch (e) {
      fail(e)
    } finally {
      setBusy(false)
    }
  }

  const add = (e: FormEvent) => {
    e.preventDefault()
    void run(async () => {
      const saved = await createStaff(token, form.username, form.password, form.role)
      setForm({ username: '', password: '', role: 'AGENT' })
      return `Đã tạo ${saved.username} (${saved.role}).`
    })
  }

  return (
    <>
      <div className="admin-header">
        <h1>Nhân viên</h1>
        <button type="button" className="btn" onClick={onLogout}>Đăng xuất</button>
      </div>
      <p className="admin-intro">
        Mỗi người một tài khoản: nhật ký và hội thoại ghi đúng tên người làm. ADMIN vào mọi màn; AGENT chỉ vào Hội thoại
        (trả lời thay bot). Khoá tài khoản thì phiên đang mở hết hiệu lực trong vòng 30 giây.
        {me && <> Bạn đang đăng nhập là <b>{me.username}</b>.</>}
      </p>

      <form className="admin-toolbar staff-form" onSubmit={add} aria-label="Thêm nhân viên">
        <label>Tên đăng nhập <input value={form.username} onChange={(e) => setForm({ ...form, username: e.target.value })}
          autoComplete="off" placeholder="lan.nguyen" required /></label>
        <label>Mật khẩu <input type="password" value={form.password} onChange={(e) => setForm({ ...form, password: e.target.value })}
          autoComplete="new-password" minLength={8} required /></label>
        <label>Vai trò <select value={form.role} onChange={(e) => setForm({ ...form, role: e.target.value as StaffRole })}>
          <option value="AGENT">{ROLE_LABEL.AGENT}</option>
          <option value="ADMIN">{ROLE_LABEL.ADMIN}</option>
        </select></label>
        <button type="submit" className="btn btn-primary" disabled={busy}>Thêm nhân viên</button>
      </form>

      {status && <p className="notice" role="status">{status}</p>}
      {error && <p className="error" role="alert">{error}</p>}

      <div className="table-wrap">
        <table className="product-table">
          <thead>
            <tr><th>Tên đăng nhập</th><th>Vai trò</th><th>Trạng thái</th><th>Tạo lúc</th><th><span className="sr-only">Thao tác</span></th></tr>
          </thead>
          <tbody>
            {rows?.map((s) => (
              <tr key={s.id} className={s.active ? undefined : 'row-hidden'}>
                <td><code>{s.username}</code></td>
                <td>{ROLE_LABEL[s.role]}</td>
                <td><span className={s.active ? 'badge badge-on' : 'badge badge-off'}>{s.active ? 'Đang dùng' : 'Đã khoá'}</span></td>
                <td>{formatVnDateTime(s.createdAt)}</td>
                <td>
                  {resetting?.id === s.id ? (
                    <form className="row-actions" onSubmit={(e) => {
                      e.preventDefault()
                      void run(async () => {
                        await resetStaffPassword(token, s.id, resetting.password)
                        setResetting(null)
                        return `Đã đặt lại mật khẩu cho ${s.username}.`
                      })
                    }}>
                      <label className="sr-only" htmlFor={`pw-${s.id}`}>Mật khẩu mới</label>
                      <input id={`pw-${s.id}`} type="password" minLength={8} required autoComplete="new-password"
                        value={resetting.password} onChange={(e) => setResetting({ id: s.id, password: e.target.value })} />
                      <button type="submit" className="btn btn-sm btn-primary" disabled={busy}>Lưu mật khẩu</button>
                      <button type="button" className="btn btn-sm" onClick={() => setResetting(null)}>Thôi</button>
                    </form>
                  ) : (
                    <div className="row-actions">
                      <button type="button" className="btn btn-sm" disabled={busy}
                        onClick={() => void run(async () => {
                          const saved = await updateStaff(token, s.id, { active: !s.active })
                          return saved.active ? `Đã mở khoá ${saved.username}.` : `Đã khoá ${saved.username}.`
                        })}>{s.active ? 'Khoá' : 'Mở khoá'}</button>
                      <button type="button" className="btn btn-sm" disabled={busy}
                        onClick={() => void run(async () => {
                          const saved = await updateStaff(token, s.id, { role: s.role === 'ADMIN' ? 'AGENT' : 'ADMIN' })
                          return `${saved.username} giờ là ${saved.role}.`
                        })}>{s.role === 'ADMIN' ? 'Chuyển thành AGENT' : 'Chuyển thành ADMIN'}</button>
                      <button type="button" className="btn btn-sm" onClick={() => setResetting({ id: s.id, password: '' })}>Đặt lại mật khẩu…</button>
                    </div>
                  )}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </>
  )
}
