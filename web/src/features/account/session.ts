import { useSyncExternalStore } from 'react'
import { ApiError } from '../../shared/lib/http'
import { fetchMe, logoutSession } from './api'
import type { CustomerView, LoginView } from './types'

// Phiên đăng nhập của người mua (US-13). JWT nằm trong cookie HttpOnly do backend đặt (T-58.5, decisions #104):
// JavaScript không đọc được nên XSS không lấy được phiên. localStorage chỉ giữ thông tin hiển thị (email, hạn) để mở tab
// mới vẫn thấy đã đăng nhập; quyền thật luôn do cookie quyết, hết hạn / bị thu hồi thì API trả 401 và web đăng xuất.

export interface CustomerSession {
  expiresAt: string
  customer: CustomerView
}

const STORAGE_KEY = 'omniai.customer.session'
const listeners = new Set<() => void>()
let current: CustomerSession | null = load()

function isExpired(session: CustomerSession): boolean {
  return new Date(session.expiresAt).getTime() <= Date.now()
}

function load(): CustomerSession | null {
  try {
    const raw = localStorage.getItem(STORAGE_KEY)
    if (!raw) return null
    const session = JSON.parse(raw) as CustomerSession & { token?: string }
    if (session.token) {
      // Bản cũ lưu JWT trong localStorage: bỏ, khách đăng nhập lại để có cookie HttpOnly.
      localStorage.removeItem(STORAGE_KEY)
      return null
    }
    return session.customer && !isExpired(session) ? session : null
  } catch {
    return null
  }
}

function update(next: CustomerSession | null) {
  current = next
  try {
    if (next) localStorage.setItem(STORAGE_KEY, JSON.stringify(next))
    else localStorage.removeItem(STORAGE_KEY)
  } catch {
    // Bỏ qua: không lưu được thì vẫn giữ trong bộ nhớ.
  }
  listeners.forEach((listener) => listener())
}

function subscribe(listener: () => void) {
  listeners.add(listener)
  // Đăng nhập/đăng xuất ở tab khác.
  const onStorage = (event: StorageEvent) => {
    if (event.key === STORAGE_KEY) {
      current = load()
      listener()
    }
  }
  window.addEventListener('storage', onStorage)
  return () => {
    listeners.delete(listener)
    window.removeEventListener('storage', onStorage)
  }
}

export function startSession(login: LoginView) {
  update({ expiresAt: login.expiresAt, customer: login.customer })
}

/** Quên phiên ở trình duyệt (vd. API trả 401). Không gọi backend. */
export function logout() {
  update(null)
}

/** Khách bấm Đăng xuất: backend thu hồi JWT + xoá cookie, rồi quên phiên ở trình duyệt. Lỗi mạng vẫn đăng xuất. */
export async function signOut(): Promise<void> {
  try {
    await logoutSession()
  } catch {
    // 401 (đã hết hạn) hoặc lỗi mạng: cookie hết hạn tự hết hiệu lực.
  } finally {
    logout()
  }
}

export function useCustomerSession(): CustomerSession | null {
  return useSyncExternalStore(subscribe, () => current)
}

/** Kiểm lại token với backend khi mở trang: hết hạn hoặc khách không còn thì đăng xuất. Lỗi mạng thì giữ nguyên. */
export async function refreshSession(): Promise<void> {
  const session = current
  if (!session) return
  if (isExpired(session)) {
    logout()
    return
  }
  try {
    const customer = await fetchMe()
    if (current === session) update({ ...session, customer })
  } catch (err) {
    if (err instanceof ApiError && err.status === 401 && current === session) logout()
  }
}
