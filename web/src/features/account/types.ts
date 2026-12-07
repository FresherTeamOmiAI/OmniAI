import type { ProblemDetail } from '../../shared/types'

// Khớp com.omniai.identity.AuthController (T-13.1, docs/specs/api-contracts.md mục Đăng nhập người mua).

export interface CustomerView {
  id: number
  email: string
  displayName: string | null
}

export interface OtpIssued {
  expiresInSeconds: number
  resendAfterSeconds: number
}

export interface LoginView {
  token: string
  expiresAt: string
  customer: CustomerView
  newCustomer: boolean
}

export type AuthErrorCode = 'otp_invalid' | 'otp_expired' | 'otp_locked' | 'otp_rate_limited' | 'otp_send_failed'

// Mã liên kết OMNI (US-22, T-22.1): khớp com.omniai.identity.LinkCodeService, api-contracts.md mục "Mã liên kết OMNI".

export type LinkChannel = 'SHOPEE' | 'TIKTOK'

export interface LinkCodeIssued {
  code: string
  expiresAt: string
  expiresInSeconds: number
}

/** Danh tính sàn đã gõ mã, chờ khách xác nhận. `channelUser` đã che, vd. `***abc`. */
export interface LinkRequest {
  id: number
  channel: LinkChannel
  channelUser: string
  claimedAt: string
  confirmBefore: string
}

export interface LinkedView {
  channel: LinkChannel
  channelUser: string
  linkedAt: string
}

/**
 * Gợi ý liên kết xác suất (US-37, T-37.4): người mua sàn chưa liên kết, giống khách (điểm ≥ 0,8). Không có tên, SĐT,
 * mã người mua (gợi ý có thể sai người); `reasons` là mã bằng chứng làm tăng điểm, vd. `NAME_SAME`, `PHONE_TAIL_SAME`.
 */
export interface LinkSuggestion {
  id: number
  channel: LinkChannel
  orderCount: number
  lastOrderAt: string | null
  score: number
  reasons: string[]
  /** Shop đã kiểm và duyệt gợi ý (US-38); khách vẫn phải tự xác nhận. */
  reviewed: boolean
}

export type LinkErrorCode = 'link_code_invalid' | 'link_code_expired' | 'link_locked' | 'identity_already_linked'
  | 'order_claim_invalid' | 'order_lookup_unavailable' | 'suggestion_stale'

export interface LinkProblem extends ProblemDetail {
  code?: LinkErrorCode
}

/** ProblemDetail của /api/auth: có `code`; 401 sai mã có `attemptsLeft`; 423/429 có `retryAfterSeconds`. */
export interface AuthProblem extends ProblemDetail {
  code?: AuthErrorCode
  attemptsLeft?: number
  retryAfterSeconds?: number
}

// Dữ liệu cá nhân (US-30, T-30.1): khớp com.omniai.privacy.PersonalDataService, api-contracts.md mục "Dữ liệu cá nhân".

export type ConsentType = 'PERSONAL_DATA' | 'CHANNEL_LINK' | 'HEALTH_DATA' | 'REMINDER'

export interface ConsentEntry {
  type: ConsentType
  action: 'GRANTED' | 'WITHDRAWN'
  at: string
}

export interface IdentityData {
  id: number
  channel: 'WEB' | LinkChannel
  externalId: string
  linkedBy: string | null
  consentAt: string | null
  createdAt: string
  /** false với danh tính WEB: đó là tài khoản, muốn gỡ thì xoá tài khoản. */
  unlinkable: boolean
}

export interface PersonalDataOverview {
  customer: { id: number; email: string; displayName: string | null; phone: string | null; createdAt: string }
  identities: IdentityData[]
  hasSkinProfile: boolean
  conversations: number
  messages: number
  orders: number
  consents: ConsentEntry[]
}

export interface ErasedView {
  conversations: number
  ordersAnonymized: number
  identities: number
}

/** Hồ sơ da (US-19, `GET/PUT /api/me/profile`). `skinType`, `skinConcerns` là mã trong shared/vocabulary. */
export interface SkinProfile {
  customerId: number
  skinType: string | null
  skinConcerns: string[]
  allergies: string[]
  pregnant: boolean
  source: 'FORM' | 'CHAT'
  healthConsentAt: string
  updatedAt: string
}

/** Body PUT. `consent` luôn true: form bắt tick đồng ý lưu dữ liệu sức khoẻ trước khi gửi. */
export interface SkinProfileInput {
  skinType: string | null
  skinConcerns: string[]
  allergies: string[]
  pregnant: boolean
  consent: true
}

// Nhắc mua lại & hạn dùng (US-39, T-39.2): khớp com.omniai.reminder.ReminderService, api-contracts.md mục "Nhắc mua lại".

export type ReminderKind = 'REPURCHASE' | 'EXPIRY'

/** 1 nhắc đến hạn. `eventOn`: ngày ước tính dùng hết (REPURCHASE) hoặc hết hạn sau mở (EXPIRY). */
export interface ReminderItem {
  id: number
  kind: ReminderKind
  productId: number
  sku: string
  productName: string
  eventOn: string
  dueOn: string
  channel: 'WEB' | 'SHOPEE' | 'TIKTOK'
  orderId: number
}

export interface Reminders {
  enabled: boolean
  enabledAt: string | null
  items: ReminderItem[]
}
