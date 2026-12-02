import { useCallback, useEffect, useState } from 'react'
import { useSearchParams } from 'react-router'
import { formatVnDateTime, formatVnd } from '../../shared/lib/format'
import { ApiError } from '../../shared/lib/http'
import type { Page } from '../../shared/types'
import { LoginForm, loadToken, saveToken } from '../product-admin'
import { cancelOrder, confirmOrder, listOrders, type AdminOrder, type CancelReason, type OrderQuery } from './api'

// Admin > Đơn sàn (US-53, T-53.1, SRS UC-27): đơn Shopee / TikTok đã về hub; xác nhận hoặc huỷ, hub đẩy ra đúng sàn.
// Huỷ thì hub cộng lại tồn đã trừ và đẩy tồn mới ra mọi sàn. Owner: LucVT.

const CHANNELS = [
  { value: '', label: 'Mọi sàn' },
  { value: 'SHOPEE', label: 'Shopee' },
  { value: 'TIKTOK', label: 'TikTok Shop' },
] as const

/** Trạng thái gốc của sàn → nhãn + màu. Không có trong bảng thì hiện mã gốc. */
const STATUS_LABEL: Record<string, { label: string; badge: string }> = {
  UNPAID: { label: 'Chưa thanh toán', badge: 'badge-scheduled' },
  ON_HOLD: { label: 'Tạm giữ', badge: 'badge-scheduled' },
  READY_TO_SHIP: { label: 'Chờ xác nhận', badge: 'badge-scheduled' },
  AWAITING_SHIPMENT: { label: 'Chờ xác nhận', badge: 'badge-scheduled' },
  PROCESSED: { label: 'Đã xác nhận', badge: 'badge-on' },
  AWAITING_COLLECTION: { label: 'Đã xác nhận', badge: 'badge-on' },
  SHIPPED: { label: 'Đang giao', badge: 'badge-on' },
  IN_TRANSIT: { label: 'Đang giao', badge: 'badge-on' },
  DELIVERED: { label: 'Đã giao', badge: 'badge-on' },
  COMPLETED: { label: 'Hoàn tất', badge: 'badge-on' },
  CANCELLED: { label: 'Đã huỷ', badge: 'badge-off badge-disabled' },
}
const STATUS_FILTERS = ['READY_TO_SHIP', 'AWAITING_SHIPMENT', 'PROCESSED', 'AWAITING_COLLECTION', 'UNPAID', 'COMPLETED', 'CANCELLED']

const REASONS: { value: CancelReason; label: string }[] = [
  { value: 'OUT_OF_STOCK', label: 'Hết hàng' },
  { value: 'CUSTOMER_REQUEST', label: 'Khách yêu cầu huỷ' },
  { value: 'UNDELIVERABLE_AREA', label: 'Không giao được tới địa chỉ' },
]

const channelLabel = (c: string) => CHANNELS.find((x) => x.value === c)?.label ?? c

export function OrderAdminPage() {
  const [token, setToken] = useState<string | null>(loadToken)
  const [notice, setNotice] = useState<string | null>(null)
  const logout = useCallback((message: string | null = null) => {
    saveToken(null)
    setNotice(message)
    setToken(null)
  }, [])
  const login = (t: string) => {
    saveToken(t)
    setNotice(null)
    setToken(t)
  }
  return (
    <main id="main" tabIndex={-1} className="admin">
      {token
        ? <OrderTable token={token} onLogout={() => logout()}
            onUnauthorized={() => logout('Phiên đăng nhập không còn hợp lệ, hãy đăng nhập lại.')} />
        : <LoginForm notice={notice} onLogin={login} />}
    </main>
  )
}

function readQuery(params: URLSearchParams): OrderQuery {
  const channel = params.get('channel') ?? ''
  return {
    channel: channel === 'SHOPEE' || channel === 'TIKTOK' ? channel : '',
    status: params.get('status') ?? '',
    page: Math.max(0, Number(params.get('page')) || 0),
  }
}

interface TableProps {
  token: string
  onLogout: () => void
  onUnauthorized: () => void
}

function OrderTable({ token, onLogout, onUnauthorized }: TableProps) {
  const [params, setParams] = useSearchParams()
  const query = readQuery(params)
  const [reload, setReload] = useState(0)
  const [result, setResult] = useState<{ key: string; page: Page<AdminOrder> | null } | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [status, setStatus] = useState<string | null>(null)
  const [busyId, setBusyId] = useState<number | null>(null)
  const [cancelling, setCancelling] = useState<{ id: number; reason: CancelReason } | null>(null)

  const key = `${JSON.stringify(query)}#${reload}`
  const loading = result?.key !== key
  const data = result?.page ?? null

  const fail = useCallback((e: unknown) => {
    if (e instanceof ApiError && e.status === 401) return onUnauthorized()
    setError((e as Error).message)
  }, [onUnauthorized])

  const { channel, status: statusFilter, page } = query
  useEffect(() => {
    let current = true
    listOrders(token, { channel, status: statusFilter, page })
      .then((p) => {
        if (!current) return
        setResult({ key, page: p })
        setError(null)
      })
      .catch((e) => {
        if (!current) return
        setResult((r) => ({ key, page: r?.page ?? null }))
        fail(e)
      })
    return () => {
      current = false
    }
  }, [token, channel, statusFilter, page, key, fail])

  const update = (patch: Partial<OrderQuery>) => {
    const next = { ...query, page: 0, ...patch }
    const p = new URLSearchParams()
    if (next.channel) p.set('channel', next.channel)
    if (next.status) p.set('status', next.status)
    if (next.page) p.set('page', String(next.page))
    setParams(p)
  }

  async function act(order: AdminOrder, action: () => Promise<AdminOrder>, done: (o: AdminOrder) => string) {
    setBusyId(order.id)
    setError(null)
    setStatus(null)
    try {
      const saved = await action()
      setStatus(done(saved))
      setCancelling(null)
      setReload((n) => n + 1)
    } catch (e) {
      fail(e)
    } finally {
      setBusyId(null)
    }
  }

  const totalPages = data ? Math.max(1, Math.ceil(data.total / data.size)) : 1

  return (
    <>
      <div className="admin-header">
        <h1>Đơn sàn</h1>
        <button type="button" className="btn" onClick={onLogout}>Đăng xuất</button>
      </div>
      <p className="admin-intro">
        Đơn Shopee, TikTok Shop đã về hub. Xác nhận hoặc huỷ ở đây thì hub gửi sang đúng sàn; huỷ thì tồn kho được cộng
        lại và đẩy ra mọi sàn. Sàn chưa kết nối thì không có nút.
      </p>

      <div className="admin-toolbar order-toolbar">
        <div className="promo-chips" role="group" aria-label="Lọc theo sàn">
          {CHANNELS.map((c) => (
            <button key={c.value} type="button" className={query.channel === c.value ? 'chip chip-active' : 'chip'}
              aria-pressed={query.channel === c.value} onClick={() => update({ channel: c.value })}>{c.label}</button>
          ))}
        </div>
        <label className="sr-only" htmlFor="ord-status">Trạng thái</label>
        <select id="ord-status" value={query.status} onChange={(e) => update({ status: e.target.value })}>
          <option value="">Mọi trạng thái</option>
          {STATUS_FILTERS.map((s) => <option key={s} value={s}>{STATUS_LABEL[s]?.label ?? s} ({s})</option>)}
        </select>
        <span className="muted toolbar-count" aria-live="polite">{loading ? 'Đang tải…' : data ? `${data.total} đơn` : ''}</span>
      </div>

      {status && <p className="notice" role="status">{status}</p>}
      {error && <p className="error" role="alert">{error}</p>}

      <div className="table-wrap">
        <table className={loading && data ? 'product-table is-loading' : 'product-table'} aria-busy={loading}>
          <thead>
            <tr>
              <th>Sàn</th>
              <th>Mã đơn</th>
              <th>Sản phẩm</th>
              <th>Tổng</th>
              <th>Trạng thái</th>
              <th><span className="sr-only">Thao tác</span></th>
            </tr>
          </thead>
          <tbody>
            {data?.items.length === 0 && (
              <tr><td colSpan={6} className="muted">
                {query.channel || query.status ? 'Không có đơn nào khớp bộ lọc.' : 'Chưa có đơn sàn nào về hub.'}
              </td></tr>
            )}
            {data?.items.map((o) => {
              const s = STATUS_LABEL[o.status] ?? { label: o.status, badge: 'badge-off' }
              const busy = busyId === o.id
              return (
                <tr key={o.id} className={o.status === 'CANCELLED' ? 'row-hidden' : undefined}>
                  <td>{channelLabel(o.channel)}</td>
                  <td>
                    <code>{o.externalOrderId}</code>
                    <span className="cell-sub">{formatVnDateTime(o.createdAt)}{o.buyer ? ` · người mua ${o.buyer}` : ''}</span>
                  </td>
                  <td>
                    <ul className="order-items">
                      {o.items.map((i) => (
                        <li key={i.sku}>
                          {i.quantity} × {i.productName} <span className="muted">({i.sku}{i.onHub ? '' : ', không có trên hub'})</span>
                        </li>
                      ))}
                    </ul>
                  </td>
                  <td>{formatVnd(o.totalAmount)}</td>
                  <td><span className={`badge ${s.badge}`} title={o.status}>{s.label}</span></td>
                  <td>
                    {cancelling?.id === o.id ? (
                      <div className="order-cancel">
                        <label className="sr-only" htmlFor={`reason-${o.id}`}>Lý do huỷ</label>
                        <select id={`reason-${o.id}`} value={cancelling.reason}
                          onChange={(e) => setCancelling({ id: o.id, reason: e.target.value as CancelReason })}>
                          {REASONS.map((r) => <option key={r.value} value={r.value}>{r.label}</option>)}
                        </select>
                        <div className="row-actions">
                          <button type="button" className="btn btn-sm btn-danger" disabled={busy}
                            onClick={() => act(o, () => cancelOrder(token, o.id, cancelling.reason),
                              (saved) => `Đã huỷ đơn ${saved.externalOrderId} trên ${channelLabel(saved.channel)}, tồn kho đã cộng lại.`)}>
                            {busy ? 'Đang huỷ…' : 'Huỷ đơn'}
                          </button>
                          <button type="button" className="btn btn-sm" onClick={() => setCancelling(null)}>Thôi</button>
                        </div>
                      </div>
                    ) : (
                      <div className="row-actions">
                        {o.canConfirm && (
                          <button type="button" className="btn btn-sm btn-primary" disabled={busy}
                            onClick={() => act(o, () => confirmOrder(token, o.id),
                              (saved) => `Đã xác nhận đơn ${saved.externalOrderId} trên ${channelLabel(saved.channel)}.`)}>
                            {busy ? 'Đang gửi…' : 'Xác nhận'}
                          </button>
                        )}
                        {o.canCancel && (
                          <button type="button" className="btn btn-sm" disabled={busy}
                            onClick={() => setCancelling({ id: o.id, reason: 'OUT_OF_STOCK' })}>Huỷ…</button>
                        )}
                      </div>
                    )}
                  </td>
                </tr>
              )
            })}
          </tbody>
        </table>
      </div>

      {data && totalPages > 1 && (
        <nav className="pager" aria-label="Phân trang">
          <button type="button" className="btn btn-sm" disabled={query.page === 0} onClick={() => update({ page: query.page - 1 })}>‹ Trước</button>
          <span>Trang {query.page + 1}/{totalPages}</span>
          <button type="button" className="btn btn-sm" disabled={query.page + 1 >= totalPages} onClick={() => update({ page: query.page + 1 })}>Sau ›</button>
        </nav>
      )}
    </>
  )
}
