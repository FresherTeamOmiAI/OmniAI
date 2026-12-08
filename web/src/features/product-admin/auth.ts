// Đăng nhập màn admin bằng tài khoản nhân viên (T-58.6, decisions #105). Backend đặt cookie HttpOnly `omniai_staff`
// (JS không đọc được) sau POST /api/admin/session. sessionStorage chỉ giữ "đang đăng nhập là ai" để hiện màn và nav,
// không chứa mật khẩu hay token; quyền thật do cookie quyết (hết hạn / bị khoá thì API trả 401 và màn tự đăng xuất).
// Chuỗi `Basic ...` vẫn được nhận cho bench / script (adminHeaders gửi nó ở header Authorization).
import { ApiError, requestJson } from '../../shared/lib/http'

const KEY = 'omniai.admin.session'
const OLD_BASIC_KEY = 'omniai.admin.basic'

export type StaffRole = 'ADMIN' | 'AGENT'

export interface StaffSession {
  username: string
  role: StaffRole
}

/** Giá trị đánh dấu phiên cookie, truyền qua các màn như "token" trước đây. */
const MARK = 'staff-session:'

/** Header Authorization dạng Basic (UTF-8 rồi base64). Chỉ dùng cho client API, màn admin không gửi nữa. */
export function basicToken(username: string, password: string): string {
  const bytes = new TextEncoder().encode(`${username}:${password}`)
  let binary = ''
  bytes.forEach((b) => (binary += String.fromCharCode(b)))
  return `Basic ${btoa(binary)}`
}

/** Header cho API admin: phiên cookie thì không gửi Authorization; X-Requested-With để 401 không bật hộp đăng nhập. */
export function adminHeaders(token: string): Record<string, string> {
  const headers: Record<string, string> = { 'X-Requested-With': 'XMLHttpRequest' }
  if (token.startsWith('Basic ')) headers.Authorization = token
  return headers
}

export function staffSession(token: string | null): StaffSession | null {
  if (!token?.startsWith(MARK)) return null
  const [username, role] = token.slice(MARK.length).split(':')
  return username && (role === 'ADMIN' || role === 'AGENT') ? { username, role } : null
}

/** Đăng nhập: đúng thì backend đặt cookie, trả "token" đánh dấu phiên. Sai mật khẩu hoặc bị khoá: ApiError 401. */
export async function startStaffSession(username: string, password: string): Promise<string> {
  const me = await requestJson<StaffSession>('/api/admin/session', {
    method: 'POST', body: { username, password }, headers: { 'X-Requested-With': 'XMLHttpRequest' },
  })
  return `${MARK}${me.username}:${me.role}`
}

export function loadToken(): string | null {
  try {
    sessionStorage.removeItem(OLD_BASIC_KEY) // bản cũ giữ chuỗi Basic (mật khẩu base64): bỏ
    return sessionStorage.getItem(KEY)
  } catch {
    return null
  }
}

/** null = đăng xuất: backend thu hồi phiên và xoá cookie (lỗi mạng / đã hết hạn thì bỏ qua). */
export function saveToken(token: string | null): void {
  if (!token) {
    requestJson('/api/admin/session', { method: 'DELETE', headers: { 'X-Requested-With': 'XMLHttpRequest' } })
      .catch((e) => { if (!(e instanceof ApiError)) return })
  }
  try {
    if (token) sessionStorage.setItem(KEY, token)
    else sessionStorage.removeItem(KEY)
  } catch {
    // Trình duyệt chặn storage: vẫn dùng được trong lần mở trang này.
  }
}
