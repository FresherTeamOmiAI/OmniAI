import { requestJson } from '../../shared/lib/http'
import type { BotReply, ChannelType } from '../../shared/types'
import { adminHeaders } from '../product-admin/auth'

// API simulator cần tài khoản admin (T-24.3, decisions #85): token Basic lấy từ cổng đăng nhập admin dùng chung.
// X-Requested-With: backend trả 401 không kèm WWW-Authenticate nên trình duyệt không bật hộp đăng nhập riêng.
export function simulate(token: string, channel: ChannelType, text: string, messageId?: string): Promise<BotReply> {
  return requestJson(`/api/simulator/${channel.toLowerCase()}/messages`, {
    method: 'POST',
    body: { userId: 'admin-tester', text, messageId },
    headers: adminHeaders(token),
  })
}
