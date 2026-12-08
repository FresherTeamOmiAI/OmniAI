import { useCallback, useEffect, useRef, useState } from 'react'
import { requestJson, wsUrl } from '../../shared/lib/http'
import { useCustomerSession } from '../account'
import type { BotReply, ProductCard, WsErrorReply } from '../../shared/types'

export interface ChatLine {
  id: string
  from: 'me' | 'bot'
  text: string
  handoff?: boolean
  /** Câu nhân viên shop gõ (admin trả lời thay bot, US-35), không phải bot. */
  agent?: boolean
  error?: boolean
  /** Thẻ sản phẩm của các dòng gợi ý trong câu (T-43.3); widget không tải catalog nữa. */
  products?: ProductCard[]
}

export type ChatStatus = 'connecting' | 'open' | 'closed'

const RECONNECT_INTERVAL_MS = 3000
// Lớn hơn timeout gọi AI Brain của backend (omniai.brain.timeout = 30s) để server kịp trả câu thật hoặc fallback.
const REPLY_TIMEOUT_MS = 35_000
const TIMEOUT_TEXT = 'Shop đang bận, bạn thử lại sau nhé.'
const INVALID_MESSAGE_TEXT = 'Tin nhắn không hợp lệ, bạn gửi lại giúp shop nhé.'

function isErrorReply(data: unknown): data is WsErrorReply {
  return typeof data === 'object' && data !== null && 'error' in data
}

/** Đổi JWT lấy vé 1 lần (30 s) để mở WebSocket: JWT không còn nằm trên URL /ws/chat (T-24.7). */
// Vé 1 lần đổi bằng cookie phiên HttpOnly (T-58.5), không còn JWT trong JS.
function fetchTicket(): Promise<{ ticket: string }> {
  return requestJson('/api/me/ws-ticket', { method: 'POST' })
}

// Kết nối kênh WEB qua WebSocket /ws/chat. Có tự kết nối lại và báo trạng thái rõ ràng.
// Đã đăng nhập (US-13) thì lấy vé ở /api/me/ws-ticket rồi mở ?ticket= để backend gắn hội thoại vào tài khoản.
export function useChatSocket() {
  const customerId = useCustomerSession()?.customer.id ?? null
  const [lines, setLines] = useState<ChatLine[]>([])
  const [status, setStatus] = useState<ChatStatus>('connecting')
  const [isPending, setIsPending] = useState(false)
  const socketRef = useRef<WebSocket | null>(null)
  const reconnectTimerRef = useRef<number | null>(null)
  const explicitlyClosedRef = useRef(false)
  const connectRef = useRef<() => void>(() => {})
  const replyTimerRef = useRef<number | null>(null)
  // Lần nối đang chờ vé: bỏ kết quả của lần cũ nếu đã nối lại / đóng widget trong lúc chờ.
  const attemptRef = useRef(0)

  const clearReplyTimer = useCallback(() => {
    if (replyTimerRef.current !== null) {
      window.clearTimeout(replyTimerRef.current)
      replyTimerRef.current = null
    }
  }, [])

  const open = useCallback((url: string) => {
    const socket = new WebSocket(url)
    socketRef.current = socket

    socket.onopen = () => {
      setStatus('open')
    }

    socket.onclose = () => {
      setStatus('closed')
      clearReplyTimer()
      setIsPending(false)
      if (!explicitlyClosedRef.current) {
        // Tự động kết nối lại sau 3s nếu mất kết nối bất ngờ
        reconnectTimerRef.current = window.setTimeout(() => {
          connectRef.current()
        }, RECONNECT_INTERVAL_MS)
      }
    }

    socket.onerror = () => {
      setStatus('closed')
      clearReplyTimer()
      setIsPending(false)
    }

    socket.onmessage = (event) => {
      clearReplyTimer()
      setIsPending(false)
      try {
        const data: unknown = JSON.parse(event.data)
        if (isErrorReply(data)) {
          // Server báo lỗi (vd. invalid_message): hiện thông báo, không coi là câu trả lời của bot.
          setLines((prev) => [
            ...prev,
            { id: `${data.messageId ?? crypto.randomUUID()}-err`, from: 'bot', text: INVALID_MESSAGE_TEXT, error: true },
          ])
          return
        }
        const reply = data as BotReply & { agent?: boolean }
        // US-35: nhân viên đang lo hội thoại thì bot không trả lời (finalText rỗng): chỉ tắt trạng thái chờ.
        if (!reply.finalText) return
        setLines((prev) => [
          ...prev,
          {
            id: reply.messageId + '-bot',
            from: 'bot',
            text: reply.finalText,
            handoff: reply.handoff,
            agent: reply.agent === true,
            products: reply.products ?? [],
          },
        ])
      } catch (err) {
        console.error('Lỗi giải mã phản hồi WebSocket:', err)
      }
    }
  }, [clearReplyTimer])

  const connect = useCallback(() => {
    if (reconnectTimerRef.current !== null) {
      window.clearTimeout(reconnectTimerRef.current)
      reconnectTimerRef.current = null
    }

    if (
      socketRef.current &&
      (socketRef.current.readyState === WebSocket.OPEN ||
        socketRef.current.readyState === WebSocket.CONNECTING)
    ) {
      return
    }

    setStatus('connecting')
    const attempt = ++attemptRef.current
    if (customerId) {
      fetchTicket()
        .then(({ ticket }) => {
          if (attempt !== attemptRef.current || explicitlyClosedRef.current) return
          open(wsUrl(`/ws/chat?ticket=${encodeURIComponent(ticket)}`))
        })
        .catch(() => {
          if (attempt !== attemptRef.current || explicitlyClosedRef.current) return
          // Không lấy được vé: thử lại như mất kết nối, không lặng lẽ nối thành khách vãng lai.
          setStatus('closed')
          reconnectTimerRef.current = window.setTimeout(() => connectRef.current(), RECONNECT_INTERVAL_MS)
        })
      return
    }
    open(wsUrl('/ws/chat'))
  }, [customerId, open])

  useEffect(() => {
    connectRef.current = connect
  }, [connect])

  useEffect(() => {
    explicitlyClosedRef.current = false
    connect()

    return () => {
      explicitlyClosedRef.current = true
      clearReplyTimer()
      if (reconnectTimerRef.current !== null) {
        window.clearTimeout(reconnectTimerRef.current)
        reconnectTimerRef.current = null
      }
      if (socketRef.current) {
        socketRef.current.close()
        socketRef.current = null
      }
    }
  }, [connect, clearReplyTimer])

  const reconnect = useCallback(() => {
    explicitlyClosedRef.current = false
    if (socketRef.current) {
      socketRef.current.close()
      socketRef.current = null
    }
    connect()
  }, [connect])

  const send = useCallback((text: string) => {
    if (socketRef.current?.readyState !== WebSocket.OPEN) return false
    const messageId = crypto.randomUUID()
    socketRef.current.send(JSON.stringify({ messageId, text }))
    setLines((prev) => [...prev, { id: messageId, from: 'me', text }])
    setIsPending(true)
    clearReplyTimer()
    replyTimerRef.current = window.setTimeout(() => {
      replyTimerRef.current = null
      setIsPending(false)
      setLines((prev) => [...prev, { id: messageId + '-timeout', from: 'bot', text: TIMEOUT_TEXT, error: true }])
    }, REPLY_TIMEOUT_MS)
    return true
  }, [clearReplyTimer])

  return { lines, status, isPending, send, reconnect }
}
