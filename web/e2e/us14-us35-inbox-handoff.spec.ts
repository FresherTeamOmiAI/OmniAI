import { expect, test, type Page } from '@playwright/test'
import {
  BACKEND, RUN, SHOPEE_SIM, TIKTOK_SIM, adminApi, adminAuth, adminLogin, chat, eventually, latestConversation, openChat,
} from './support'

// US-14 mục C (admin xem hội thoại) và US-35 mục B (chuyển nhân viên), docs/testcases/US-14.md, US-35.md.
// Dữ liệu tạo mới với đuôi RUN nên chạy lại nhiều lần không đụng nhau.
const WEB_USER = `ui14-web-${RUN}`
const SHOPEE_USER = `ui14-shopee-${RUN}`
const TIKTOK_USER = `ui14-tiktok-${RUN}`


test.beforeAll(async ({ request }) => {
  // Bước chuẩn bị mục B của US-14: 1 hội thoại mỗi kênh qua simulator của hub.
  for (const [channel, userId, text] of [
    ['web', WEB_USER, 'Kem chống nắng cho da dầu?'],
    ['shopee', SHOPEE_USER, 'Mua trên website có rẻ hơn không? Cho mình link'],
    ['tiktok', TIKTOK_USER, 'Serum nào đặc trị mụn?'],
  ]) {
    const response = await request.post(`${BACKEND}/api/simulator/${channel}/messages`, { headers: adminAuth, data: { userId, text } })
    expect(response.ok(), `${channel}: ${response.status()}`).toBeTruthy()
  }
})

async function rowFor(page: Page, user: string) {
  return page.locator('.inbox-item').filter({ has: page.locator('.inbox-item-user', { hasText: user }) })
}

test.describe('US-14 · Admin xem hội thoại', () => {
  test('TC-14-01 chưa đăng nhập thì có form, sai mật khẩu thì báo lỗi', async ({ page }) => {
    await page.goto('/admin/conversations')
    await expect(page.getByRole('heading', { name: 'Đăng nhập admin' })).toBeVisible()
    await page.getByLabel('Tên đăng nhập').fill('admin')
    await page.getByLabel('Mật khẩu').fill(`sai-${RUN}`)
    await page.getByRole('button', { name: 'Đăng nhập' }).click()
    await expect(page.getByRole('alert')).toHaveText('Sai tài khoản hoặc mật khẩu.')
  })

  test('TC-14-02, 03 danh sách mới nhất trước, lọc theo kênh lên URL', async ({ page }) => {
    await adminLogin(page, '/admin/conversations')
    const first = page.locator('.inbox-item').first()
    await expect(first.locator('.channel-tag')).toBeVisible()
    await expect(first.locator('time')).toBeVisible()
    await expect(first.locator('.inbox-item-user')).not.toBeEmpty()
    await expect(first.locator('.inbox-item-badges')).toContainText(/\d+ tin/)
    // Mới nhất trước: 3 hội thoại vừa tạo đứng trong trang đầu.
    for (const user of [WEB_USER, SHOPEE_USER, TIKTOK_USER]) await expect(await rowFor(page, user)).toBeVisible()

    for (const [chip, label, code] of [['Shopee', 'Shopee', 'SHOPEE'], ['TikTok Shop', 'TikTok Shop', 'TIKTOK']]) {
      await page.getByRole('group', { name: 'Kênh' }).getByRole('button', { name: chip, exact: true }).click()
      await expect(page).toHaveURL(new RegExp(`channel=${code}`))
      await expect(page.locator('.toolbar-count')).toHaveText(/\d+ hội thoại/)
      const tags = await page.locator('.inbox-item .channel-tag').allTextContents()
      expect(tags.length).toBeGreaterThan(0)
      expect(new Set(tags)).toEqual(new Set([label]))
    }
    await page.getByRole('button', { name: 'Mọi kênh' }).click()
    await expect(page).not.toHaveURL(/channel=/)
  })

  test('TC-14-04 chi tiết có tin khách, finalText và rawText', async ({ page }) => {
    await adminLogin(page, '/admin/conversations?channel=SHOPEE')
    await (await rowFor(page, SHOPEE_USER)).click()
    const thread = page.locator('.thread')
    await expect(thread.getByRole('heading', { name: `Shopee · ${SHOPEE_USER}` })).toBeVisible()
    await expect(thread.locator('.msg-in .msg-text').first()).toHaveText('Mua trên website có rẻ hơn không? Cho mình link')
    await expect(thread.locator('.msg-out').first().getByText('Khách nhận (finalText)')).toBeVisible()
  })

  test('TC-14-05, 06 lọc "Có vi phạm"; câu bị chặn tô đỏ, câu bị sửa tô vàng, có danh sách luật', async ({ page }) => {
    await adminLogin(page, '/admin/conversations')
    await page.getByLabel('Có vi phạm').check()
    await expect(page).toHaveURL(/violation=1/)
    const rows = page.locator('.inbox-item')
    await expect(rows.first()).toBeVisible()
    const count = await rows.count()
    for (let i = 0; i < count; i++) await expect(rows.nth(i).locator('.badge-warn')).toContainText('câu bị can thiệp')
    await rows.first().click()
    const flagged = page.locator('.msg-out.msg-blocked, .msg-out.msg-flagged').first()
    await expect(flagged).toBeVisible()
    const blocked = (await flagged.getAttribute('class'))!.includes('msg-blocked')
    await expect(flagged.locator('.msg-badges')).toContainText(blocked ? 'Bị chặn, gửi câu thay thế' : 'Đã sửa theo luật')
    await expect(flagged.locator('.msg-violations li').first()).toContainText(/·/)
    // Màu nền: đỏ nhạt / vàng nhạt khác nền câu bot thường.
    const background = await flagged.evaluate((el) => getComputedStyle(el).backgroundColor)
    expect(background).not.toBe('rgba(0, 0, 0, 0)')
  })

  test('TC-14-07 lọc "Cần nhân viên"', async ({ page }) => {
    await adminLogin(page, '/admin/conversations?handoff=1')
    const rows = page.locator('.inbox-item')
    await expect(rows.first()).toBeVisible()
    const count = await rows.count()
    for (let i = 0; i < count; i++) {
      await expect(rows.nth(i).locator('.inbox-item-badges')).toContainText(/cần nhân viên|Chờ nhân viên|đang trả lời/)
    }
  })

  test('TC-14-08, 09 lọc theo ngày, bỏ lọc', async ({ page }) => {
    await adminLogin(page, '/admin/conversations')
    const today = new Date().toLocaleDateString('en-CA', { timeZone: 'Asia/Ho_Chi_Minh' })
    await page.getByLabel('Từ ngày').fill(today)
    await page.getByLabel('Đến ngày').fill(today)
    await expect(page).toHaveURL(new RegExp(`from=${today}.*to=${today}`))
    await expect(await rowFor(page, WEB_USER)).toBeVisible()
    // Khoảng chắc chắn không có dữ liệu (hệ thống chạy từ 2026).
    await page.getByLabel('Từ ngày').fill('2020-01-01')
    await page.getByLabel('Đến ngày').fill('2020-01-02')
    await expect(page.getByText('Không có hội thoại nào khớp.')).toBeVisible()
    await page.locator('.inbox-list').getByRole('button', { name: 'Bỏ lọc' }).click()
    await expect(page).toHaveURL(/\/admin\/conversations$/)
    await expect(page.locator('.inbox-item').first()).toBeVisible()
  })

  test('TC-14-10 F5 giữ bộ lọc và hội thoại đang mở', async ({ page }) => {
    await adminLogin(page, '/admin/conversations?channel=WEB')
    await (await rowFor(page, WEB_USER)).click()
    await expect(page).toHaveURL(/id=\d+/)
    const url = page.url()
    await page.reload()
    expect(page.url()).toBe(url)
    await expect(page.locator('.thread').getByRole('heading', { name: `Web · ${WEB_USER}` })).toBeVisible()
    await expect(page.getByRole('button', { name: 'Web', exact: true })).toHaveAttribute('aria-pressed', 'true')
  })

  test('TC-14-11 màn 390 px: 1 cột, không tràn ngang, có nút quay lại danh sách', async ({ page }) => {
    await page.setViewportSize({ width: 390, height: 800 })
    await adminLogin(page, '/admin/conversations')
    const noHorizontalScroll = () => page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)
    expect(await noHorizontalScroll()).toBe(true)
    await page.locator('.inbox-item').first().click()
    await expect(page.locator('.inbox-list')).toBeHidden()
    expect(await noHorizontalScroll()).toBe(true)
    await page.getByRole('button', { name: '‹ Danh sách' }).click()
    await expect(page.locator('.inbox-list')).toBeVisible()
  })

  test('TC-14-12 TikTok báo lỗi gửi: badge "Gửi lỗi sau 1 lần" và "Cần nhân viên"', async ({ page, request }) => {
    const buyer = `ui14-tt-${RUN}`
    await request.post(`${TIKTOK_SIM}/sim/faults`, { data: { block_sending: true } })
    try {
      await request.post(`${TIKTOK_SIM}/sim/buyer/messages`, { data: { buyer_user_id: buyer, text: 'chào shop' } })
      const row = await eventually(async () => {
        const c = await latestConversation(request, 'TIKTOK').catch(() => null)
        return c && c.channelUserId === buyer && c.handoffStatus !== 'NONE' ? c : null
      }, 60_000, 'hội thoại TikTok vào hàng chờ do gửi lỗi')
      await adminLogin(page, `/admin/conversations?handoff=1&id=${row.id}`)
      const failed = page.locator('.msg-out').filter({ hasText: 'Gửi lỗi sau 1 lần' })
      await expect(failed).toBeVisible()
      await expect(failed.locator('.msg-badges')).toContainText('Cần nhân viên')
      await expect(await rowFor(page, buyer)).toBeVisible()
      await adminApi(request, 'POST', `/api/conversations/${row.id}/release`, {})
    } finally {
      await request.post(`${TIKTOK_SIM}/sim/faults`, { data: { block_sending: false } })
    }
  })
})

test.describe('US-35 · Chuyển nhân viên', () => {
  test('TC-35-01..04, 06 web: xin gặp người, admin nhận và trả lời, trả cho bot', async ({ browser, request }) => {
    const customer = await browser.newPage()
    await customer.goto('/')
    await openChat(customer)
    // TC-35-01
    await chat(customer, 'cho mình gặp nhân viên')
    await expect(customer.locator('.chat-handoff').last()).toHaveText('Đã chuyển cho nhân viên hỗ trợ')
    await expect(customer.locator('.chat-line-bot').last()).toContainText('nhân viên')

    const conv = await eventually(async () => {
      const c = await latestConversation(request, 'WEB')
      return c.handoffStatus === 'WAITING' ? c : null
    }, 15_000, 'hội thoại web vào hàng chờ')

    // TC-35-02
    const admin = await browser.newPage()
    await adminLogin(admin, '/admin/conversations')
    await admin.getByRole('tab', { name: /Hàng chờ nhân viên/ }).click()
    const queued = admin.locator('.inbox-item').filter({ has: admin.locator('.inbox-item-user', { hasText: conv.channelUserId }) })
    await expect(queued.locator('.badge-danger')).toHaveText('Chờ nhân viên · khách xin gặp người')

    // TC-35-03: bot im lặng, admin thấy tin trong ≤ 5 s (+ thời gian tải).
    await queued.click()
    const botLinesBefore = await customer.locator('.chat-line-bot').count()
    await chat(customer, 'alo shop')
    await expect(admin.locator('.msg-in .msg-text', { hasText: 'alo shop' })).toBeVisible({ timeout: 12_000 })
    expect(await customer.locator('.chat-line-bot').count()).toBe(botLinesBefore)

    // TC-35-04
    await admin.getByRole('button', { name: 'Nhận hội thoại' }).click()
    await expect(admin.locator('.handoff-bar')).toContainText('admin đang trả lời thay bot')
    await admin.getByLabel('Trả lời khách qua Web').fill('Dạ em là Lan, em hỗ trợ bạn nhé')
    await admin.getByRole('button', { name: 'Gửi', exact: true }).click()
    const agentLine = customer.locator('.chat-line-agent').last()
    await expect(agentLine).toContainText('Dạ em là Lan, em hỗ trợ bạn nhé')
    await expect(agentLine.locator('.chat-agent')).toHaveText('Nhân viên shop')
    await expect(admin.locator('.msg-agent .msg-who')).toContainText('Nhân viên admin')

    // TC-35-06
    await admin.getByRole('button', { name: 'Trả cho bot' }).click()
    // Đang ở tab Hàng chờ: hội thoại rời hàng chờ nên biến khỏi danh sách.
    await expect(queued).toHaveCount(0)
    const before = await customer.locator('.chat-line-bot:not(.chat-line-agent)').count()
    await chat(customer, 'kem chống nắng cho da dầu?')
    await expect(customer.locator('.chat-line-bot:not(.chat-line-agent)')).toHaveCount(before + 1, { timeout: 60_000 })
    const queue = await adminApi<{ items: { id: number }[] }>(request, 'GET', '/api/conversations/queue?size=100')
    expect(queue.items.some((c) => c.id === conv.id)).toBe(false)

    // TC-35-10: khách đóng tab, admin trả lời → báo không gửi được, câu không lưu.
    await customer.close()
    await admin.goto(`/admin/conversations?channel=WEB&id=${conv.id}`)
    await expect(admin.locator('.handoff-bar')).toContainText('Bot đang trả lời hội thoại này.')
    await admin.getByLabel('Trả lời khách qua Web').fill('Bạn còn ở đó không ạ?')
    await admin.getByRole('button', { name: 'Gửi', exact: true }).click()
    await expect(admin.locator('.reply-box [role=alert]')).toContainText('Khách không còn mở khung chat')
    await expect(admin.locator('.msg-text', { hasText: 'Bạn còn ở đó không ạ?' })).toHaveCount(0)
    await adminApi(request, 'POST', `/api/conversations/${conv.id}/release`, {})
  })

  test('TC-35-05 Shopee: câu nhân viên có zalo bị luật kênh chặn, khách không nhận', async ({ page, request }) => {
    const conv = await latestConversation(request, 'SHOPEE', SHOPEE_USER)
    await adminLogin(page, `/admin/conversations?channel=SHOPEE&id=${conv.id}`)
    await page.getByLabel('Trả lời khách qua Shopee').fill('Bạn nhắn zalo 0912 345 678 để được tư vấn nhanh nhé')
    await page.getByRole('button', { name: 'Gửi', exact: true }).click()
    const alert = page.locator('.reply-box [role=alert]')
    await expect(alert).toBeVisible()
    await expect(alert.locator('.msg-violations code').first()).not.toBeEmpty()
    await expect(page.locator('.msg-agent')).toHaveCount(0)
    await adminApi(request, 'POST', `/api/conversations/${conv.id}/release`, {}).catch(() => undefined)
  })

  test('TC-35-08 TikTok: buyer gõ trên :8090/ui, câu admin hiện với vai CUSTOMER_SERVICE', async ({ browser, request }) => {
    const buyer = `ui35-tt-${RUN}`
    const sim = await browser.newPage()
    await sim.goto(`${TIKTOK_SIM}/ui`)
    await sim.getByRole('button', { name: '+ Buyer mới' }).click()
    await sim.locator('#buyerId').fill(buyer)
    await sim.locator('#buyerText').fill('nhân viên ơi')
    await sim.locator('#sendBtn').click()
    const conv = await eventually(async () => {
      const c = await latestConversation(request, 'TIKTOK').catch(() => null)
      return c && c.channelUserId === buyer && c.handoffStatus === 'WAITING' ? c : null
    }, 30_000, 'hội thoại TikTok vào hàng chờ')
    const admin = await browser.newPage()
    await adminLogin(admin, `/admin/conversations?view=queue&id=${conv.id}`)
    await admin.getByLabel('Trả lời khách qua TikTok Shop').fill(`Dạ shop hỗ trợ bạn ạ (${RUN})`)
    await admin.getByRole('button', { name: 'Gửi', exact: true }).click()
    await expect(admin.locator('.msg-agent')).toContainText(`Dạ shop hỗ trợ bạn ạ (${RUN})`)
    await expect(sim.locator('#messages .msg.role-CUSTOMER_SERVICE .bubble', { hasText: `(${RUN})` })).toBeVisible({ timeout: 20_000 })
    await adminApi(request, 'POST', `/api/conversations/${conv.id}/release`, {})
  })

  test('TC-35-09 Shopee: buyer xin tư vấn viên, câu admin hiện ở tab chat simulator Shopee', async ({ browser, request }) => {
    const buyerId = String(7_000_000 + (Date.now() % 1_000_000))
    const name = `ui35-sp-${RUN}`
    const sim = await browser.newPage()
    await sim.goto(`${SHOPEE_SIM}/ui`)
    await sim.getByRole('button', { name: '+ Buyer mới' }).click()
    await sim.locator('#buyerId').fill(buyerId)
    await sim.locator('#buyerName').fill(name)
    await sim.locator('#buyerText').fill('gặp tư vấn viên')
    await sim.locator('#sendBtn').click()
    const conv = await eventually(async () => {
      const c = await latestConversation(request, 'SHOPEE').catch(() => null)
      return c && c.channelUserId === buyerId && c.handoffStatus === 'WAITING' ? c : null
    }, 30_000, 'hội thoại Shopee vào hàng chờ')
    const admin = await browser.newPage()
    await adminLogin(admin, `/admin/conversations?view=queue&id=${conv.id}`)
    await admin.getByLabel('Trả lời khách qua Shopee').fill(`Dạ tư vấn viên đây ạ (${RUN})`)
    await admin.getByRole('button', { name: 'Gửi', exact: true }).click()
    await expect(admin.locator('.msg-agent')).toContainText(`(${RUN})`)
    await sim.locator('#convList li', { hasText: name }).click()
    await expect(sim.locator('#messages').getByText(`Dạ tư vấn viên đây ạ (${RUN})`)).toBeVisible({ timeout: 20_000 })
    await adminApi(request, 'POST', `/api/conversations/${conv.id}/release`, {})
  })
})
