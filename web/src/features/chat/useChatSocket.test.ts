import { act, renderHook } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useChatSocket } from './useChatSocket'

const mocks = vi.hoisted(() => ({ session: null as null | { customer: { id: number } } }))
vi.mock('../account', () => ({ useCustomerSession: () => mocks.session }))

// WebSocket giả: test tự gọi open/close/message thay cho server.
class FakeSocket {
  static readonly CONNECTING = 0
  static readonly OPEN = 1
  static readonly CLOSING = 2
  static readonly CLOSED = 3
  static instances: FakeSocket[] = []

  readyState = FakeSocket.CONNECTING
  sent: string[] = []
  onopen: (() => void) | null = null
  onclose: (() => void) | null = null
  onerror: (() => void) | null = null
  onmessage: ((event: { data: string }) => void) | null = null
  readonly url: string

  constructor(url: string) {
    this.url = url
    FakeSocket.instances.push(this)
  }

  send(data: string) {
    this.sent.push(data)
  }

  close() {
    this.readyState = FakeSocket.CLOSED
  }

  serverOpen() {
    this.readyState = FakeSocket.OPEN
    this.onopen?.()
  }

  serverSend(payload: unknown) {
    this.onmessage?.({ data: JSON.stringify(payload) })
  }

  serverDrop() {
    this.readyState = FakeSocket.CLOSED
    this.onclose?.()
  }
}

const latest = () => FakeSocket.instances[FakeSocket.instances.length - 1]

beforeEach(() => {
  FakeSocket.instances = []
  vi.useFakeTimers()
  vi.stubGlobal('WebSocket', FakeSocket)
})

afterEach(() => {
  mocks.session = null
  vi.useRealTimers()
  vi.unstubAllGlobals()
})

function openChat() {
  const hook = renderHook(() => useChatSocket())
  act(() => latest().serverOpen())
  return hook
}

describe('useChatSocket', () => {
  it('nối tới /ws/chat (khách chưa đăng nhập không gửi token) và báo open', () => {
    const { result } = openChat()

    expect(latest().url).toBe(`ws://${location.host}/ws/chat`)
    expect(result.current.status).toBe('open')
  })

  it('gửi tin: thêm dòng của khách, chờ; nhận câu trả lời thì hiện finalText kèm thẻ sản phẩm', () => {
    const { result } = openChat()

    act(() => {
      expect(result.current.send('kem chống nắng cho da dầu')).toBe(true)
    })
    const sent = JSON.parse(latest().sent[0])
    expect(sent.text).toBe('kem chống nắng cho da dầu')
    expect(result.current.isPending).toBe(true)

    act(() =>
      latest().serverSend({ messageId: sent.messageId, finalText: 'Bạn thử kem A nhé', handoff: false, products: [{ sku: 'A' }] }),
    )
    expect(result.current.isPending).toBe(false)
    expect(result.current.lines.map((l) => [l.from, l.text])).toEqual([
      ['me', 'kem chống nắng cho da dầu'],
      ['bot', 'Bạn thử kem A nhé'],
    ])
    expect(result.current.lines[1].products).toEqual([{ sku: 'A' }])
  })

  it('finalText rỗng (nhân viên đang lo hội thoại, US-35): chỉ tắt trạng thái chờ, không thêm dòng', () => {
    const { result } = openChat()
    act(() => {
      result.current.send('alo')
    })

    act(() => latest().serverSend({ messageId: 'm1', finalText: '', handoff: true }))

    expect(result.current.isPending).toBe(false)
    expect(result.current.lines).toHaveLength(1)
  })

  it('server báo invalid_message: hiện dòng lỗi, không coi là câu của bot', () => {
    const { result } = openChat()

    act(() => latest().serverSend({ error: 'invalid_message', messageId: 'm2' }))

    expect(result.current.lines[0]).toMatchObject({ from: 'bot', error: true })
  })

  it('quá 35 s không có trả lời: hiện câu "Shop đang bận"', () => {
    const { result } = openChat()
    act(() => {
      result.current.send('còn hàng không')
    })

    act(() => vi.advanceTimersByTime(35_000))

    expect(result.current.isPending).toBe(false)
    expect(result.current.lines[1]).toMatchObject({ from: 'bot', error: true, text: 'Shop đang bận, bạn thử lại sau nhé.' })
  })

  it('mất kết nối bất ngờ: báo closed rồi tự nối lại sau 3 s', () => {
    const { result } = openChat()

    act(() => latest().serverDrop())
    expect(result.current.status).toBe('closed')
    expect(FakeSocket.instances).toHaveLength(1)

    act(() => vi.advanceTimersByTime(3000))
    expect(FakeSocket.instances).toHaveLength(2)
    expect(result.current.status).toBe('connecting')
  })

  it('chưa mở kết nối thì send trả false và không gửi gì', () => {
    const { result } = renderHook(() => useChatSocket())

    let ok = true
    act(() => {
      ok = result.current.send('xin chào')
    })

    expect(ok).toBe(false)
    expect(latest().sent).toHaveLength(0)
  })

  it('đóng widget (unmount): không tự nối lại', () => {
    const { unmount } = openChat()

    unmount()
    act(() => vi.advanceTimersByTime(10_000))

    expect(FakeSocket.instances).toHaveLength(1)
  })

  it('khách đã đăng nhập: lấy vé 1 lần bằng cookie phiên rồi mở ?ticket=, không có JWT trong JS (T-24.7, T-58.5)', async () => {
    mocks.session = { customer: { id: 7 } }
    document.cookie = 'XSRF-TOKEN=csrf-1'
    const fetchMock = vi.fn().mockResolvedValue(Response.json({ ticket: 've-1lan', expiresInSeconds: 30 }))
    vi.stubGlobal('fetch', fetchMock)

    renderHook(() => useChatSocket())
    await act(async () => {
      await Promise.resolve()
      await Promise.resolve()
    })

    const [path, init] = fetchMock.mock.calls[0]
    expect(path).toBe('/api/me/ws-ticket')
    expect(init.method).toBe('POST')
    expect(init.credentials).toBe('same-origin')
    expect(init.headers).toEqual({ 'X-XSRF-TOKEN': 'csrf-1' })
    expect(latest().url).toBe(`ws://${location.host}/ws/chat?ticket=ve-1lan`)
  })

  it('không lấy được vé: báo closed và thử lại sau 3 s, không nối thành khách vãng lai', async () => {
    mocks.session = { customer: { id: 7 } }
    document.cookie = 'XSRF-TOKEN=csrf-1'
    const fetchMock = vi.fn().mockResolvedValue(new Response('down', { status: 502 }))
    vi.stubGlobal('fetch', fetchMock)

    const { result } = renderHook(() => useChatSocket())
    await act(async () => {
      await Promise.resolve()
      await Promise.resolve()
      await Promise.resolve()
    })

    expect(FakeSocket.instances).toHaveLength(0)
    expect(result.current.status).toBe('closed')
    await act(async () => {
      vi.advanceTimersByTime(3000)
      await Promise.resolve()
    })
    expect(fetchMock).toHaveBeenCalledTimes(2)
  })
})
