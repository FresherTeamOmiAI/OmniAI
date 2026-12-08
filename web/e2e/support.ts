import { readFileSync } from 'node:fs'
import { expect, type APIRequestContext, type Page } from '@playwright/test'

// Dùng chung cho các spec trình duyệt (T-58.4). Mọi địa chỉ đọc từ biến môi trường để chạy được trên máy khác.
export const BACKEND = process.env.BACKEND_URL ?? 'http://localhost:8080'
export const TIKTOK_SIM = process.env.TIKTOK_SIM_URL ?? 'http://localhost:8090'
export const SHOPEE_SIM = process.env.SHOPEE_SIM_URL ?? 'http://localhost:8091'
const ADMIN_USER = process.env.ADMIN_USERNAME ?? 'admin'
const ADMIN_PASS = process.env.ADMIN_PASSWORD ?? 'admin'
// File log backend (run-backend.bat ghi vào logs\backend.log) để đọc mã OTP khi OTP_SENDER=log.
const BACKEND_LOG = process.env.BACKEND_LOG ?? '../logs/backend.log'

/** Đuôi riêng cho mỗi lần chạy: dữ liệu test (khách, hội thoại, khuyến mãi) không đụng nhau giữa các lần. */
export const RUN = Date.now().toString(36)

export const adminAuth = { Authorization: `Basic ${Buffer.from(`${ADMIN_USER}:${ADMIN_PASS}`).toString('base64')}` }

/** Đăng nhập màn admin (form Basic). Đang ở trang admin bất kỳ. */
export async function adminLogin(page: Page, path: string) {
  await page.goto(path)
  const form = page.getByRole('heading', { name: 'Đăng nhập admin' })
  const loggedIn = page.getByRole('button', { name: 'Đăng xuất' })
  await expect(form.or(loggedIn).first()).toBeVisible()
  if (await loggedIn.count()) return // phiên admin của tab vẫn còn
  await page.getByLabel('Tên đăng nhập').fill(ADMIN_USER)
  await page.getByLabel('Mật khẩu').fill(ADMIN_PASS)
  await page.getByRole('button', { name: 'Đăng nhập' }).click()
  await expect(page.getByRole('heading', { name: 'Đăng nhập admin' })).toBeHidden()
}

/** Gọi API admin của backend (Basic). */
export async function adminApi<T = unknown>(request: APIRequestContext, method: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE',
  path: string, data?: unknown): Promise<T> {
  const response = await request.fetch(`${BACKEND}${path}`, { method, headers: adminAuth, data })
  expect(response.ok(), `${method} ${path} → ${response.status()} ${await response.text()}`).toBeTruthy()
  const text = await response.text()
  return (text ? JSON.parse(text) : null) as T
}

/** Mã OTP mới nhất của email trong log backend (OTP_SENDER=log), chờ tối đa 10 s. */
export async function otpFromLog(email: string, after: number): Promise<string> {
  const pattern = new RegExp(`OTP cho ${email.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}: (\\d{6})`, 'g')
  for (let i = 0; i < 40; i++) {
    let log = ''
    try {
      log = readFileSync(BACKEND_LOG, 'utf8')
    } catch {
      throw new Error(`Không đọc được log backend ${BACKEND_LOG}: đặt BACKEND_LOG trỏ tới file log, backend chạy OTP_SENDER=log`)
    }
    const matches = [...log.slice(after).matchAll(pattern)]
    if (matches.length) return matches[matches.length - 1][1]
    await new Promise((r) => setTimeout(r, 250))
  }
  throw new Error(`Không thấy OTP cho ${email} trong ${BACKEND_LOG}`)
}

function logSize(): number {
  try {
    return readFileSync(BACKEND_LOG, 'utf8').length
  } catch {
    return 0
  }
}

/** Khách đăng nhập bằng email + OTP trên web (US-13). */
export async function customerLogin(page: Page, email: string, next = '/') {
  const mark = logSize()
  await page.goto(`/login?next=${encodeURIComponent(next)}`)
  await page.getByRole('textbox', { name: 'Email' }).fill(email)
  await page.getByRole('checkbox').check()
  await page.getByRole('button', { name: 'Gửi mã' }).click()
  await expect(page.getByRole('heading', { name: 'Nhập mã xác thực' })).toBeVisible()
  await page.getByLabel('Mã 6 số').fill(await otpFromLog(email, mark))
  await page.getByRole('button', { name: 'Đăng nhập' }).click()
  await expect(page.getByRole('heading', { name: 'Nhập mã xác thực' })).toBeHidden()
}

/** Mở widget chat trên trang hiện tại. */
export async function openChat(page: Page) {
  await page.getByRole('button', { name: /Tư vấn mỹ phẩm/ }).click()
  await expect(page.getByPlaceholder('Nhập câu hỏi…')).toBeEnabled()
}

/** Gửi 1 câu ở widget, chờ hết trạng thái đang trả lời. Trả về số dòng bot sau khi gửi. */
export async function chat(page: Page, text: string) {
  const input = page.getByPlaceholder('Nhập câu hỏi…')
  await input.fill(text)
  await page.getByRole('button', { name: 'Gửi', exact: true }).click()
  await expect(page.locator('.chat-progress')).toBeHidden({ timeout: 60_000 })
}

export interface ConversationRow {
  id: number
  channel: string
  channelUserId: string
  conversationId: string
  handoffStatus: 'NONE' | 'WAITING' | 'ASSIGNED'
  handoffReason: string | null
  lastText: string | null
}

/** Hội thoại mới nhất (theo tin cuối) của 1 kênh, tuỳ chọn lọc theo người dùng kênh. */
export async function latestConversation(request: APIRequestContext, channel: string, user?: string): Promise<ConversationRow> {
  const page = await adminApi<{ items: ConversationRow[] }>(request, 'GET', `/api/conversations?channel=${channel}&size=50`)
  const row = page.items.find((c) => !user || c.channelUserId === user)
  expect(row, `không có hội thoại ${channel} ${user ?? ''}`).toBeTruthy()
  return row!
}

/** Chờ 1 điều kiện bất đồng bộ (đồng bộ ra sàn, webhook...) tối đa `timeout` ms. */
export async function eventually<T>(probe: () => Promise<T | null | undefined | false>, timeout = 20_000, what = 'điều kiện'): Promise<T> {
  const until = Date.now() + timeout
  for (;;) {
    const value = await probe()
    if (value) return value
    if (Date.now() > until) throw new Error(`Hết ${timeout} ms mà chưa đạt ${what}`)
    await new Promise((r) => setTimeout(r, 500))
  }
}
