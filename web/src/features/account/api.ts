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

// Từ T-58.5 các API /api/me/** đi bằng cookie phiên HttpOnly (trình duyệt tự gửi), JS không còn giữ JWT.
export function fetchMe(): Promise<CustomerView> {
  return requestJson('/api/me')
}

/** Đăng xuất: backend thu hồi JWT của phiên và xoá cookie. */
export function logoutSession(): Promise<void> {
  return requestJson('/api/me/logout', { method: 'POST' })
}

/** Lấy mã OMNI-XXXXXX (T-22.2). Mã cũ chưa ai gõ bị thu hồi. */
export function issueLinkCode(): Promise<LinkCodeIssued> {
  return requestJson('/api/me/link-codes', { method: 'POST' })
}

/** Danh tính sàn đã gõ mã, đang chờ khách xác nhận (T-22.4). */
export function fetchLinkRequests(): Promise<LinkRequest[]> {
  return requestJson('/api/me/link-requests')
}

/** Liên kết bằng mã đơn sàn + 3 số cuối SĐT (US-26). Chỉ gọi khi khách đã tick đồng ý nên luôn gửi consent=true. */
export function claimOrder(channel: LinkChannel, orderId: string, phoneLast3: string): Promise<LinkedView> {
  return requestJson('/api/me/order-claims', {
    method: 'POST', body: { channel, orderId, phoneLast3, consent: true },
  })
}

/** Chỉ gọi khi khách đã tick đồng ý trên trang nên luôn gửi consent=true. */
export function confirmLink(id: number): Promise<LinkedView> {
  return requestJson(`/api/me/link-requests/${id}/confirm`, { method: 'POST', body: { consent: true } })
}

export function rejectLink(id: number): Promise<void> {
  return requestJson(`/api/me/link-requests/${id}/reject`, { method: 'POST' })
}

// Gợi ý liên kết xác suất (US-37, UC-11): "Có phải bạn cũng mua ở X?". Hub không gắn gì tới khi khách xác nhận.

export function fetchLinkSuggestions(): Promise<LinkSuggestion[]> {
  return requestJson('/api/me/link-suggestions')
}

export function confirmSuggestion(id: number): Promise<LinkedView> {
  return requestJson(`/api/me/link-suggestions/${id}/confirm`, { method: 'POST', body: { consent: true } })
}

export function rejectSuggestion(id: number): Promise<void> {
  return requestJson(`/api/me/link-suggestions/${id}/reject`, { method: 'POST' })
}

// Dữ liệu cá nhân (US-30, UC-12)

export function fetchPersonalData(): Promise<PersonalDataOverview> {
  return requestJson('/api/me/data')
}

/** Toàn bộ dữ liệu dạng JSON để khách lưu về máy. */
export function exportPersonalData(): Promise<unknown> {
  return requestJson('/api/me/data/export')
}

export function unlinkIdentity(id: number): Promise<void> {
  return requestJson(`/api/me/identities/${id}`, { method: 'DELETE' })
}

/** Hồ sơ da của khách (US-19). Chưa khai → `null` (backend trả 404). */
export async function fetchSkinProfile(): Promise<SkinProfile | null> {
  try {
    return await requestJson<SkinProfile>('/api/me/profile')
  } catch (err) {
    if (err instanceof ApiError && err.status === 404) return null
    throw err
  }
}

/** Khai hoặc sửa hồ sơ da từ form web (`source = FORM`). */
export function saveSkinProfile(input: SkinProfileInput): Promise<SkinProfile> {
  return requestJson('/api/me/profile', { method: 'PUT', body: input })
}

/** Xoá hồ sơ da = rút đồng ý lưu dữ liệu sức khoẻ (US-19 API, log consent ở US-30). */
export function deleteSkinProfile(): Promise<void> {
  return requestJson('/api/me/profile', { method: 'DELETE' })
}

/** Bước 2 của xoá tài khoản: gõ lại email. */
export function erasePersonalData(confirmEmail: string): Promise<ErasedView> {
  return requestJson('/api/me/data/erase', { method: 'POST', body: { confirmEmail } })
}

// Hội thoại của tôi (T-58.9): xem và tự xoá từng hội thoại ở mọi kênh đã liên kết.

export interface MyConversation {
  id: number
  channel: LinkChannel | 'WEB'
  startedAt: string
  lastMessageAt: string
  messageCount: number
}

export function fetchMyConversations(): Promise<MyConversation[]> {
  return requestJson('/api/me/conversations')
}

export function deleteMyConversation(id: number): Promise<void> {
  return requestJson(`/api/me/conversations/${id}`, { method: 'DELETE' })
}

// Nhắc mua lại & hạn dùng (US-39): chỉ hiện trên web, không gửi ra kênh sàn.

export function fetchReminders(): Promise<Reminders> {
  return requestJson('/api/me/reminders')
}

/** Bật / tắt nhắc (consent REMINDER). Tắt thì shop xoá mọi nhắc đã tính. */
export function setReminderConsent(enabled: boolean): Promise<Reminders> {
  return requestJson('/api/me/reminders/consent', { method: 'PUT', body: { enabled } })
}

export function dismissReminder(id: number): Promise<void> {
  return requestJson(`/api/me/reminders/${id}/dismiss`, { method: 'POST' })
}
