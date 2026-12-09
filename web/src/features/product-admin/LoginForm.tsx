import { useState } from 'react'
import { ApiError } from '../../shared/lib/http'
import { startStaffSession } from './auth'

interface Props {
  notice: string | null
  onLogin: (token: string) => void
}

// Đăng nhập màn admin bằng tài khoản nhân viên (T-58.6): backend đặt cookie phiên HttpOnly, sai thì 401.
export function LoginForm({ notice, onLogin }: Props) {
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)

  const submit = async (event: React.FormEvent) => {
    event.preventDefault()
    setBusy(true)
    try {
      onLogin(await startStaffSession(username, password))
    } catch (e) {
      setError(e instanceof ApiError && e.status === 401 ? 'Sai tài khoản hoặc mật khẩu.' : (e as Error).message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <form className="login-form" onSubmit={submit}>
      <h1>Đăng nhập admin</h1>
      <p className="muted">
        Tài khoản nhân viên do ADMIN tạo ở <code>/admin/staff</code>. Lần đầu chạy, ADMIN là <code>ADMIN_USERNAME</code> /
        <code>ADMIN_PASSWORD</code> trong <code>.env</code> của backend (mặc định khi dev: admin / admin).
      </p>
      {notice && <p className="notice notice-warning" role="status">{notice}</p>}
      <label>
        Tên đăng nhập
        <input value={username} onChange={(e) => setUsername(e.target.value)} autoComplete="username" required autoFocus />
      </label>
      <label>
        Mật khẩu
        <input type="password" value={password} onChange={(e) => setPassword(e.target.value)} autoComplete="current-password" required />
      </label>
      {error && <p className="error" role="alert">{error}</p>}
      <button type="submit" className="btn btn-primary" disabled={busy}>
        {busy ? 'Đang kiểm tra…' : 'Đăng nhập'}
      </button>
    </form>
  )
}
