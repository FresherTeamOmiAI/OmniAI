import { ApiError, postJson, requestJson } from '../../shared/lib/http'
import type {
  CustomerView, ErasedView, LinkChannel, LinkCodeIssued, LinkedView, LinkRequest, LinkSuggestion, LoginView, OtpIssued, PersonalDataOverview, Reminders, SkinProfile, SkinProfileInput,
} from './types'

/** Gửi OTP 6 số tới email (US-13). Form bắt buộc tick đồng ý xử lý dữ liệu cá nhân nên luôn gửi consent=true. */
export function requestOtp(email: string): Promise<OtpIssued> {
  return postJson('/api/auth/otp', { email, consent: true })
}

export function verifyOtp(email: string, code: string): Promise<LoginView> {
  return postJson('/api/auth/otp/verify', { email, code })
}

export function fetchMe(token: string): Promise<CustomerView> {
  return requestJson('/api/me', { headers: { Authorization: `Bearer ${token}` } })
}

const bearer = (token: string) => ({ Authorization: `Bearer ${token}` })

/** Lấy mã OMNI-XXXXXX (T-22.2). Mã cũ chưa ai gõ bị thu hồi. */
export function issueLinkCode(token: string): Promise<LinkCodeIssued> {
  return requestJson('/api/me/link-codes', { method: 'POST', headers: bearer(token) })
}

/** Danh tính sàn đã gõ mã, đang chờ khách xác nhận (T-22.4). */
export function fetchLinkRequests(token: string): Promise<LinkRequest[]> {
  return requestJson('/api/me/link-requests', { headers: bearer(token) })
}

/** Liên kết bằng mã đơn sàn + 3 số cuối SĐT (US-26). Chỉ gọi khi khách đã tick đồng ý nên luôn gửi consent=true. */
export function claimOrder(token: string, channel: LinkChannel, orderId: string, phoneLast3: string): Promise<LinkedView> {
  return requestJson('/api/me/order-claims', {
    method: 'POST', headers: bearer(token), body: { channel, orderId, phoneLast3, consent: true },
  })
}

/** Chỉ gọi khi khách đã tick đồng ý trên trang nên luôn gửi consent=true. */
export function confirmLink(token: string, id: number): Promise<LinkedView> {
  return requestJson(`/api/me/link-requests/${id}/confirm`, { method: 'POST', headers: bearer(token), body: { consent: true } })
}

export function rejectLink(token: string, id: number): Promise<void> {
  return requestJson(`/api/me/link-requests/${id}/reject`, { method: 'POST', headers: bearer(token) })
}

// Gợi ý liên kết xác suất (US-37, UC-11): "Có phải bạn cũng mua ở X?". Hub không gắn gì tới khi khách xác nhận.

export function fetchLinkSuggestions(token: string): Promise<LinkSuggestion[]> {
  return requestJson('/api/me/link-suggestions', { headers: bearer(token) })
}

export function confirmSuggestion(token: string, id: number): Promise<LinkedView> {
  return requestJson(`/api/me/link-suggestions/${id}/confirm`, { method: 'POST', headers: bearer(token), body: { consent: true } })
}

export function rejectSuggestion(token: string, id: number): Promise<void> {
  return requestJson(`/api/me/link-suggestions/${id}/reject`, { method: 'POST', headers: bearer(token) })
}

// Dữ liệu cá nhân (US-30, UC-12)

export function fetchPersonalData(token: string): Promise<PersonalDataOverview> {
  return requestJson('/api/me/data', { headers: bearer(token) })
}

/** Toàn bộ dữ liệu dạng JSON để khách lưu về máy. */
export function exportPersonalData(token: string): Promise<unknown> {
  return requestJson('/api/me/data/export', { headers: bearer(token) })
}

export function unlinkIdentity(token: string, id: number): Promise<void> {
  return requestJson(`/api/me/identities/${id}`, { method: 'DELETE', headers: bearer(token) })
}

/** Hồ sơ da của khách (US-19). Chưa khai → `null` (backend trả 404). */
export async function fetchSkinProfile(token: string): Promise<SkinProfile | null> {
  try {
    return await requestJson<SkinProfile>('/api/me/profile', { headers: bearer(token) })
  } catch (err) {
    if (err instanceof ApiError && err.status === 404) return null
    throw err
  }
}

/** Khai hoặc sửa hồ sơ da từ form web (`source = FORM`). */
export function saveSkinProfile(token: string, input: SkinProfileInput): Promise<SkinProfile> {
  return requestJson('/api/me/profile', { method: 'PUT', headers: bearer(token), body: input })
}

/** Xoá hồ sơ da = rút đồng ý lưu dữ liệu sức khoẻ (US-19 API, log consent ở US-30). */
export function deleteSkinProfile(token: string): Promise<void> {
  return requestJson('/api/me/profile', { method: 'DELETE', headers: bearer(token) })
}

/** Bước 2 của xoá tài khoản: gõ lại email. */
export function erasePersonalData(token: string, confirmEmail: string): Promise<ErasedView> {
  return requestJson('/api/me/data/erase', { method: 'POST', headers: bearer(token), body: { confirmEmail } })
}

// Nhắc mua lại & hạn dùng (US-39): chỉ hiện trên web, không gửi ra kênh sàn.

export function fetchReminders(token: string): Promise<Reminders> {
  return requestJson('/api/me/reminders', { headers: bearer(token) })
}

/** Bật / tắt nhắc (consent REMINDER). Tắt thì shop xoá mọi nhắc đã tính. */
export function setReminderConsent(token: string, enabled: boolean): Promise<Reminders> {
  return requestJson('/api/me/reminders/consent', { method: 'PUT', headers: bearer(token), body: { enabled } })
}

export function dismissReminder(token: string, id: number): Promise<void> {
  return requestJson(`/api/me/reminders/${id}/dismiss`, { method: 'POST', headers: bearer(token) })
}
