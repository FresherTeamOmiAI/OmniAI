import { requestJson } from '../../shared/lib/http'
import type { Page } from '../../shared/types'
import type { ConversationView, InboxFilter, MessageView } from './types'
import { adminHeaders } from '../product-admin/auth'

// API xem hội thoại (US-11, T-14.2). Cần Basic ADMIN như /api/admin/**.
const BASE = '/api/conversations'
export const LIST_SIZE = 20
export const MESSAGE_SIZE = 100

function call<T>(token: string, path: string, body?: unknown): Promise<T> {
  // X-Requested-With: backend trả 401 không kèm WWW-Authenticate nên trình duyệt không bật hộp đăng nhập riêng.
  const headers = adminHeaders(token)
  return body === undefined ? requestJson(path, { headers }) : requestJson(path, { method: 'POST', headers, body })
}

export function listConversations(token: string, filter: InboxFilter): Promise<Page<ConversationView>> {
  const params = new URLSearchParams({ page: String(filter.page), size: String(LIST_SIZE) })
  if (filter.channel) params.set('channel', filter.channel)
  if (filter.from) params.set('from', filter.from)
  if (filter.to) params.set('to', filter.to)
  if (filter.hasViolation) params.set('hasViolation', 'true')
  if (filter.handoff) params.set('handoff', 'true')
  if (filter.customerId != null) params.set('customerId', String(filter.customerId))
  return call(token, `${BASE}?${params}`)
}

/** Hàng chờ nhân viên (US-35): hội thoại WAITING / ASSIGNED, chuyển trước đứng trước. */
export function listQueue(token: string, page: number): Promise<Page<ConversationView>> {
  return call(token, `${BASE}/queue?page=${page}&size=${LIST_SIZE}`)
}

export function claimConversation(token: string, id: number): Promise<ConversationView> {
  return call(token, `${BASE}/${id}/claim`, {})
}

export function releaseConversation(token: string, id: number): Promise<ConversationView> {
  return call(token, `${BASE}/${id}/release`, {})
}

/** Admin trả lời thay bot. 422 policy_blocked (kèm violations), 409 người khác đã nhận, 502 không gửi được. */
export function replyAsAgent(token: string, id: number, text: string): Promise<MessageView> {
  return call(token, `${BASE}/${id}/reply`, { text })
}

export function listMessages(token: string, conversationId: number, page: number): Promise<Page<MessageView>> {
  return call(token, `${BASE}/${conversationId}/messages?page=${page}&size=${MESSAGE_SIZE}`)
}
