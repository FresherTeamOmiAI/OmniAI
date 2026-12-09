import { requestJson, type RequestOptions } from '../../shared/lib/http'
import type { Page } from '../../shared/types'
import { adminHeaders } from '../product-admin/auth'

// Admin duyệt gộp / tách danh tính (US-38, T-38.1): khớp com.omniai.identity.admin.AdminIdentityController,
// api-contracts.md mục "Admin danh tính". Admin không gắn liên kết thay khách (decisions #90).
const BASE = '/api/admin/identities'
export const PAGE_SIZE = 20

export type MarketChannel = 'SHOPEE' | 'TIKTOK'
export type Channel = MarketChannel | 'WEB'
export type SuggestionView = 'TO_REVIEW' | 'APPROVED' | 'REJECTED' | 'DECIDED' | 'ALL'

export interface CustomerRef {
  id: number
  email: string | null
  displayName: string | null
}

export interface SuggestionRow {
  id: number
  customer: CustomerRef
  channel: MarketChannel
  buyerExternalId: string
  score: number
  reasons: string[]
  /** Quyết định của khách. */
  status: 'PENDING' | 'CONFIRMED' | 'REJECTED'
  /** Quyết định của admin. */
  review: 'APPROVED' | 'REJECTED' | null
  reviewedBy: string | null
  reviewedAt: string | null
  createdAt: string
  decidedAt: string | null
  orderCount: number
  lastOrderAt: string | null
}

export interface ProfileView {
  channel: Channel
  externalId: string | null
  name: string | null
  /** Đã che, chỉ còn 3 số cuối. */
  phone: string | null
  email: string | null
  province: string | null
  district: string | null
  skus: string[]
}

export interface SuggestionDetail {
  suggestion: SuggestionRow
  customerSide: ProfileView[]
  buyerSide: ProfileView | null
}

export interface CustomerSummary {
  id: number
  email: string | null
  displayName: string | null
  createdAt: string
  linkedIdentities: number
  pendingSuggestions: number
}

export interface IdentityRow {
  id: number
  channel: Channel
  externalId: string
  linkedBy: string | null
  confidence: number | null
  consentAt: string | null
  createdAt: string
  orderCount: number
  conversationCount: number
}

export interface CustomerDetail {
  customer: CustomerSummary
  identities: IdentityRow[]
  suggestions: SuggestionRow[]
}

export type AuditAction = 'APPROVE_SUGGESTION' | 'REJECT_SUGGESTION' | 'UNLINK'

export interface AuditRow {
  id: number
  actor: string
  action: AuditAction
  customerId: number | null
  customerEmail: string | null
  channel: MarketChannel
  buyerExternalId: string
  suggestionId: number | null
  before: Record<string, unknown> | null
  after: Record<string, unknown> | null
  note: string | null
  createdAt: string
}

function call<T>(token: string, path: string, options: RequestOptions = {}): Promise<T> {
  return requestJson(path, { ...options, headers: adminHeaders(token) })
}

export function listSuggestions(token: string, view: SuggestionView, channel: '' | MarketChannel, page: number): Promise<Page<SuggestionRow>> {
  const params = new URLSearchParams({ view, page: String(page), size: String(PAGE_SIZE) })
  if (channel) params.set('channel', channel)
  return call(token, `${BASE}/suggestions?${params}`)
}

export const getSuggestion = (token: string, id: number): Promise<SuggestionDetail> =>
  call(token, `${BASE}/suggestions/${id}`)

export const approveSuggestion = (token: string, id: number, note: string): Promise<SuggestionRow> =>
  call(token, `${BASE}/suggestions/${id}/approve`, { method: 'POST', body: { note } })

export const rejectSuggestion = (token: string, id: number, note: string): Promise<SuggestionRow> =>
  call(token, `${BASE}/suggestions/${id}/reject`, { method: 'POST', body: { note } })

export const searchCustomers = (token: string, q: string): Promise<CustomerSummary[]> =>
  call(token, `${BASE}/customers?${new URLSearchParams({ q })}`)

export const getCustomer = (token: string, id: number): Promise<CustomerDetail> =>
  call(token, `${BASE}/customers/${id}`)

export const scanCustomer = (token: string, id: number): Promise<CustomerDetail> =>
  call(token, `${BASE}/customers/${id}/scan`, { method: 'POST' })

export const unlinkIdentity = (token: string, identityId: number, note: string): Promise<AuditRow> =>
  call(token, `${BASE}/${identityId}/unlink`, { method: 'POST', body: { note } })

/** Sản phẩm khách quan tâm gần đây ở mọi kênh (T-59.2): hỏi đúng 1 sản phẩm, hoặc bot lên đơn thay khách. */
export interface InterestRow {
  sku: string
  /** null nếu sản phẩm đã ẩn. */
  name: string | null
  channel: Channel
  kind: 'ASKED' | 'ORDERED'
  at: string
}

export const getInterests = (token: string, customerId: number): Promise<{ interests: InterestRow[] }> =>
  call(token, `/api/admin/customers/${customerId}/interests`)

export function listAudit(token: string, page: number, customerId?: number): Promise<Page<AuditRow>> {
  const params = new URLSearchParams({ page: String(page), size: String(PAGE_SIZE) })
  if (customerId) params.set('customerId', String(customerId))
  return call(token, `${BASE}/audit?${params}`)
}
