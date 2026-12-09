import { expect, test } from '@playwright/test'
import { RUN, TIKTOK_SIM, customerLogin, otpFromLog } from './support'

// Hồi quy màn khách (T-58.4): store + chi tiết + đặt thử (US-09), OTP (US-13), hồ sơ da (US-19), liên kết bằng mã đơn
// (US-26), dữ liệu cá nhân + xoá tài khoản (US-30), nhắc mua lại (US-39). TC gốc đã chạy tay; bộ này chạy lại tự động
// trước / sau khi đổi cách đăng nhập (T-58.5 cookie HttpOnly).

/** String.hashCode() của Java: simulator TikTok lộ 3 số cuối SĐT = hashCode(buyer) mod 1000. */
function last3(buyer: string): string {
  let h = 0
  for (let i = 0; i < buyer.length; i++) h = (Math.imul(31, h) + buyer.charCodeAt(i)) | 0
  return String(((h % 1000) + 1000) % 1000).padStart(3, '0')
}

test('US-09 lọc store lên URL, chi tiết có giá + INCI, chưa đăng nhập thì mời đăng nhập để đặt', async ({ page }) => {
  await page.goto('/')
  await expect(page.locator('.product-name').first()).toBeVisible()
  await page.getByRole('group', { name: 'Loại da' }).getByRole('button').nth(1).click()
  await expect(page).toHaveURL(/skin=/)
  await page.getByLabel('Loại sản phẩm').selectOption({ index: 1 })
  await expect(page).toHaveURL(/cat=/)
  const first = page.locator('.product-name').first()
  await expect(first).toBeVisible()
  await page.getByRole('button', { name: 'Bỏ lọc' }).first().click()
  await expect(page).not.toHaveURL(/skin=|cat=/)

  await page.locator('.product-link').first().click()
  await expect(page.locator('h1.detail-title')).toBeVisible()
  await expect(page.getByRole('heading', { name: /Thành phần \(INCI/ })).toBeVisible()
  await expect(page.getByRole('link', { name: 'Đăng nhập để đặt thử' })).toBeVisible()
})

test('US-13 OTP sai thì báo còn mấy lần, đúng thì đăng nhập; US-09 đặt thử gắn tài khoản', async ({ page }) => {
  const email = `ui13-${RUN}@example.com`
  await page.goto('/')
  await page.locator('.product-link').first().click()
  const detail = page.url()
  await page.getByRole('link', { name: 'Đăng nhập để đặt thử' }).click()
  await page.getByRole('textbox', { name: 'Email' }).fill(email)
  await page.getByRole('button', { name: 'Gửi mã' }).click()
  await expect(page.getByRole('alert')).toContainText('Bạn cần đồng ý')
  await page.getByRole('checkbox').check()
  await page.getByRole('button', { name: 'Gửi mã' }).click()
  await expect(page.getByRole('status')).toContainText(`Đã gửi mã 6 số tới ${email}`)
  const code = await otpFromLog(email, 0)
  const wrong = code === '000000' ? '111111' : '000000'
  await page.getByLabel('Mã 6 số').fill(wrong)
  await page.getByRole('button', { name: 'Đăng nhập' }).click()
  await expect(page.getByRole('alert')).toContainText(/Mã không đúng. Bạn còn \d+ lần thử./)
  await page.getByLabel('Mã 6 số').fill(code)
  await page.getByRole('button', { name: 'Đăng nhập' }).click()
  await expect(page).toHaveURL(detail) // quay lại trang đang xem (?next=)

  const box = page.locator('.order-box')
  const orderButton = box.getByRole('button', { name: 'Đặt thử' })
  await expect(orderButton.or(box.getByText('Hết hàng'))).toBeVisible()
  if (await orderButton.count()) {
    await box.getByRole('button', { name: 'Đặt thử' }).click()
    await expect(page.locator('.order-done')).toContainText('Đã tạo đơn thử nghiệm #')
    await expect(page.locator('.order-done')).toContainText(`Đơn gắn với tài khoản ${email}.`)
  } else {
    await expect(box).toContainText('Hết hàng')
  }
})

test('US-19 hồ sơ da: lưu loại da, vấn đề, dị ứng, mang thai; tải lại vẫn còn; rút đồng ý thì xoá', async ({ page }) => {
  await customerLogin(page, `ui19-${RUN}@example.com`, '/account/profile')
  await page.goto('/account/profile')
  await page.getByRole('group', { name: 'Loại da' }).getByRole('radio').nth(2).check()
  await page.getByRole('group', { name: 'Vấn đề da đang gặp' }).getByRole('checkbox').first().check()
  await page.getByLabel('Dị ứng, thành phần cần tránh').fill('hương liệu')
  await page.getByRole('button', { name: 'Thêm' }).click()
  await expect(page.getByRole('list', { name: 'Dị ứng đã thêm' })).toContainText('hương liệu')
  await page.getByLabel('Đang mang thai hoặc cho con bú').check()
  await page.locator('.profile-consent input').check()
  await page.getByRole('button', { name: 'Lưu hồ sơ' }).click()
  await expect(page.getByRole('button', { name: 'Rút đồng ý, xoá hồ sơ da' })).toBeVisible()

  await page.reload()
  await expect(page.getByLabel('Đang mang thai hoặc cho con bú')).toBeChecked()
  await expect(page.getByRole('list', { name: 'Dị ứng đã thêm' })).toContainText('hương liệu')

  await page.getByRole('button', { name: 'Rút đồng ý, xoá hồ sơ da' }).click()
  await page.locator('.link-card').getByRole('button', { name: 'Xoá hồ sơ da' }).click()
  await expect(page.getByRole('button', { name: 'Rút đồng ý, xoá hồ sơ da' })).toHaveCount(0)
  await page.reload()
  await expect(page.getByLabel('Đang mang thai hoặc cho con bú')).not.toBeChecked()
})

test('US-26 liên kết TikTok bằng mã đơn + 3 số cuối SĐT; sai số thì báo không khớp', async ({ page, request }) => {
  const buyer = `ui26-${RUN}`
  const products = await (await request.get(`${TIKTOK_SIM}/sim/products`)).json() as { status: string; skus: { seller_sku: string; quantity: number }[] }[]
  const sku = products.find((p) => p.status === 'ACTIVATE' && p.skus[0].quantity > 5)!.skus[0].seller_sku
  const order = await (await request.post(`${TIKTOK_SIM}/sim/orders`, { data: { buyer_user_id: buyer, items: [{ seller_sku: sku, quantity: 1 }] } })).json() as { id: string }

  await customerLogin(page, `ui26-${RUN}@example.com`, '/account/link')
  await page.goto('/account/link')
  const card = page.locator('.link-card', { has: page.getByRole('heading', { name: 'Hoặc liên kết bằng mã đơn' }) })
  await card.getByLabel('Sàn').selectOption('TIKTOK')
  await card.getByLabel('Mã đơn').fill(order.id)
  const wrong = last3(buyer) === '000' ? '111' : '000'
  await card.getByLabel('3 số cuối SĐT nhận hàng').fill(wrong)
  await card.getByRole('checkbox').check()
  await expect.poll(async () => {
    await card.getByRole('button', { name: 'Liên kết bằng mã đơn' }).click()
    return (await card.getByRole('alert').textContent().catch(() => '')) ?? ''
  }, { timeout: 20_000 }).not.toBe('')
  await card.getByLabel('3 số cuối SĐT nhận hàng').fill(last3(buyer))
  await card.getByRole('button', { name: 'Liên kết bằng mã đơn' }).click()
  await expect(page.getByText(/Đã liên kết tài khoản TikTok Shop/)).toBeVisible()
  await request.post(`${TIKTOK_SIM}/sim/orders/${order.id}/status`, { data: { status: 'CANCELLED' } })
})

test('US-30 + US-39 dữ liệu của tôi: tải JSON, bật nhắc mua lại, xoá tài khoản thì đăng xuất', async ({ page }) => {
  const email = `ui30-${RUN}@example.com`
  await customerLogin(page, email, '/account/reminders')
  await page.goto('/account/reminders')
  const consent = page.locator('.link-card', { has: page.locator('#reminder-consent') }).getByRole('checkbox')
  // Ô điều khiển theo kết quả API (bật xong mới tích), nên bấm rồi chờ tiêu đề đổi.
  if (!(await consent.isChecked())) await consent.click()
  await expect(page.getByRole('heading', { name: 'Đang bật nhắc' })).toBeVisible()

  await page.goto('/account/data')
  await expect(page.getByRole('heading', { name: 'Shop đang lưu' })).toBeVisible()
  const download = page.waitForEvent('download')
  await page.getByRole('button', { name: 'Tải dữ liệu về (JSON)' }).click()
  const file = await download
  const json = JSON.parse(await (await file.createReadStream()).toArray().then((c) => Buffer.concat(c).toString('utf8')))
  expect(JSON.stringify(json)).toContain(email)
  await expect(page.locator('.data-row', { hasText: 'Nhắc mua lại, hạn dùng' }).first()).toBeVisible()

  await page.getByRole('button', { name: 'Xoá tài khoản…' }).click()
  await page.getByLabel(/Gõ lại email/).fill(email)
  await page.getByRole('button', { name: 'Xoá vĩnh viễn' }).click()
  await expect(page).toHaveURL(/\/$/)
  await page.goto('/account/data')
  await expect(page.getByRole('heading', { name: 'Dữ liệu của tôi' })).toBeVisible()
  await expect(page.getByRole('heading', { name: 'Shop đang lưu' })).toHaveCount(0)
})

test('T-58.5 phiên khách là cookie HttpOnly: JS không thấy JWT, widget vẫn nối, đăng xuất thì token cũ hết hiệu lực', async ({ page, context, request }) => {
  await customerLogin(page, `ui585-${RUN}@example.com`)
  const cookies = await context.cookies()
  const session = cookies.find((c) => c.name === 'omniai_session')
  expect(session?.httpOnly).toBe(true)
  expect(session?.sameSite).toBe('Lax')
  const stored = await page.evaluate(() => JSON.stringify(localStorage))
  expect(stored).not.toContain(session!.value)
  expect(await page.evaluate(() => document.cookie)).not.toContain('omniai_session')

  // Widget của khách đã đăng nhập đổi vé bằng cookie rồi nối WebSocket.
  await page.goto('/')
  await page.getByRole('button', { name: /Tư vấn mỹ phẩm/ }).click()
  await expect(page.getByPlaceholder('Nhập câu hỏi…')).toBeEnabled({ timeout: 15_000 })

  await page.getByRole('button', { name: 'Đăng xuất' }).click()
  await expect(page.getByRole('link', { name: 'Đăng nhập' })).toBeVisible()
  const replay = await request.get(`${process.env.BACKEND_URL ?? 'http://localhost:8080'}/api/me`, {
    headers: { Authorization: `Bearer ${session!.value}` },
  })
  expect(replay.status()).toBe(401)
})

test('T-58.9 khách vãng lai tải lại trang vẫn thấy tin cũ; khách đăng nhập tự xoá hội thoại', async ({ page }) => {
  const question = `Kem chống nắng nào hợp da dầu (${RUN})?`
  await page.goto('/')
  await page.getByRole('button', { name: /Tư vấn mỹ phẩm/ }).click()
  await page.getByPlaceholder('Nhập câu hỏi…').fill(question)
  await page.getByRole('button', { name: 'Gửi', exact: true }).click()
  await expect(page.locator('.chat-line-bot:not(.chat-progress)').last()).toBeVisible({ timeout: 60_000 })
  const guest = (await page.context().cookies()).find((c) => c.name === 'omniai_guest')
  expect(guest?.httpOnly).toBe(true)

  await page.reload()
  // Widget có thể tự mở lại sau khi tải trang: chỉ bấm mở khi còn nút.
  const launcher = page.getByRole('button', { name: /Tư vấn mỹ phẩm/ })
  if (await launcher.isVisible()) await launcher.click()
  await expect(page.locator('.chat-line-me', { hasText: question })).toBeVisible()
  await expect(page.locator('.chat-line-bot:not(.chat-progress)').first()).toBeVisible()

  // Khách đăng nhập: hội thoại web nằm ở /account/data, xoá được.
  await customerLogin(page, `ui589-${RUN}@example.com`)
  await page.goto('/')
  if (await launcher.isVisible()) await launcher.click()
  await page.getByPlaceholder('Nhập câu hỏi…').fill('Serum cho da khô?')
  await page.getByRole('button', { name: 'Gửi', exact: true }).click()
  await expect(page.locator('.chat-line-bot:not(.chat-progress)').last()).toBeVisible({ timeout: 60_000 })
  await page.goto('/account/data')
  const section = page.locator('section', { has: page.getByRole('heading', { name: 'Hội thoại của tôi' }) })
  await expect(section.locator('.data-row')).toHaveCount(1)
  await section.getByRole('button', { name: 'Xoá hội thoại…' }).click()
  await section.getByRole('button', { name: 'Xoá hẳn' }).click()
  await expect(section.getByText('Chưa có hội thoại nào gắn với tài khoản.')).toBeVisible()
})
