import { requestJson, type RequestOptions } from '../../shared/lib/http'
import type { Page } from '../../shared/types'
import { adminHeaders } from '../product-admin/auth'

// Admin đơn sàn (US-53, T-53.1): khớp com.omniai.order.AdminMarketplaceOrderController, api-contracts.md mục "Đơn sàn".
const BASE = '/api/admin/orders'
export const PAGE_SIZE = 20

export type CancelReason = 'OUT_OF_STOCK' | 'CUSTOMER_REQUEST' | 'UNDELIVERABLE_AREA'

export interface AdminOrderLine {
  sku: string
  productName: string
  unitPrice: number
  quantity: number
  /** false: SKU sàn không có trên hub, không trừ tồn. */
  onHub: boolean
}

export interface AdminOrder {
  id: number
  channel: 'SHOPEE' | 'TIKTOK'
  externalOrderId: string
  /** Người mua đã che, vd. `***677`. */
  buyer: string | null
  status: string
  totalAmount: number
  createdAt: string
  updatedAt: string | null
  items: AdminOrderLine[]
  canConfirm: boolean
  canCancel: boolean
}

export interface OrderQuery {
  channel: '' | 'SHOPEE' | 'TIKTOK'
  status: string
  page: number
}

function call<T>(token: string, path: string, options: RequestOptions = {}): Promise<T> {
  return requestJson(path, { ...options, headers: adminHeaders(token) })
}

export function listOrders(token: string, q: OrderQuery): Promise<Page<AdminOrder>> {
  const params = new URLSearchParams({ page: String(q.page), size: String(PAGE_SIZE) })
  if (q.channel) params.set('channel', q.channel)
  if (q.status) params.set('status', q.status)
  return call(token, `${BASE}?${params}`)
}

export function confirmOrder(token: string, id: number): Promise<AdminOrder> {
  return call(token, `${BASE}/${id}/confirm`, { method: 'POST' })
}

export function cancelOrder(token: string, id: number, reason: CancelReason): Promise<AdminOrder> {
  return call(token, `${BASE}/${id}/cancel`, { method: 'POST', body: { reason } })
}
