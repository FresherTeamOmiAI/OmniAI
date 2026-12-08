import { expect, test } from '@playwright/test'
import { adminLogin, chat, eventually, latestConversation, adminApi, openChat } from './support'

// US-35 TC-35-07: ai-brain tắt → khách nhận câu "hệ thống tư vấn đang bận", hội thoại vào hàng chờ lý do "bot lỗi".
// Cần TẮT ai-brain trước khi chạy: run-ui-tests.bat hỏi rồi đặt UI_BRAIN_DOWN=1; chạy tay:
//   set UI_BRAIN_DOWN=1 && npx playwright test e2e/us35-brain-down.spec.ts
test.skip(process.env.UI_BRAIN_DOWN !== '1', 'Chỉ chạy khi đã tắt ai-brain (UI_BRAIN_DOWN=1)')

test('TC-35-07 bot lỗi: câu báo bận, hội thoại vào hàng chờ "bot lỗi"', async ({ page, browser, request }) => {
  await page.goto('/')
  await openChat(page)
  await chat(page, 'Kem chống nắng nào cho da dầu?')
  await expect(page.locator('.chat-line-bot').last()).toContainText('đang bận')

  const conv = await eventually(async () => {
    const c = await latestConversation(request, 'WEB')
    return c.handoffStatus === 'WAITING' && c.handoffReason === 'BRAIN_ERROR' ? c : null
  }, 15_000, 'hội thoại web vào hàng chờ do bot lỗi')

  const admin = await browser.newPage()
  await adminLogin(admin, '/admin/conversations?view=queue')
  const row = admin.locator('.inbox-item', { has: admin.locator('.inbox-item-user', { hasText: conv.channelUserId }) })
  await expect(row.locator('.badge-danger')).toHaveText('Chờ nhân viên · bot lỗi')
  await adminApi(request, 'POST', `/api/conversations/${conv.id}/release`, {})
})
