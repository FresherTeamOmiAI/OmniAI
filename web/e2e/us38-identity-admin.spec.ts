import { expect, test, type APIRequestContext, type Browser, type Page } from '@playwright/test'
import { RUN, SHOPEE_SIM, TIKTOK_SIM, adminApi, adminLogin, customerLogin, eventually } from './support'

// US-38 mục B: admin duyệt gộp / tách danh tính (docs/testcases/US-38.md).
// Chuẩn bị đúng như TC: khách đã liên kết Shopee bằng mã OMNI; đơn TikTok có người nhận trùng tên + 3 số cuối SĐT với đơn
// Shopee của khách. Simulator TikTok đặt tên người nhận "Buyer <id>", 3 số cuối SĐT = hashCode(id) mod 1000 (OrderBook.address).
test.describe.configure({ mode: 'serial' })

/** String.hashCode() của Java. */
function javaHash(s: string): number {
  let h = 0
  for (let i = 0; i < s.length; i++) h = (Math.imul(31, h) + s.charCodeAt(i)) | 0
  return h
}
const tail = (buyer: string) => String(((javaHash(buyer) % 1000) + 1000) % 1000).padStart(3, '0')

interface Party { email: string; shopeeBuyer: string; tiktokBuyer: string }
const partyA: Party = { email: `ui38-a-${RUN}@example.com`, shopeeBuyer: String(8_100_000 + (Date.now() % 100_000)), tiktokBuyer: `ui38-tta-${RUN}` }
const partyB: Party = { email: `ui38-b-${RUN}@example.com`, shopeeBuyer: String(8_200_000 + (Date.now() % 100_000)), tiktokBuyer: `ui38-ttb-${RUN}` }

interface ShopeeItem { item_id: number; item_sku: string; item_name: string; item_status: string; stock: number }

/** SKU đang bán trên cả 2 simulator (đã đồng bộ), còn hàng. */
async function sharedItem(request: APIRequestContext): Promise<ShopeeItem> {
  const tiktok = await (await request.get(`${TIKTOK_SIM}/sim/products`)).json() as
    { status: string; skus: { seller_sku: string; quantity: number }[] }[]
  const onTiktok = new Set(tiktok.filter((p) => p.status === 'ACTIVATE')
    .flatMap((p) => p.skus.filter((s) => s.quantity > 5).map((s) => s.seller_sku)))
  const shopee = await (await request.get(`${SHOPEE_SIM}/sim/ui/items`)).json() as ShopeeItem[]
  const item = shopee.find((i) => i.item_status === 'NORMAL' && i.stock > 5 && onTiktok.has(i.item_sku))
  expect(item, 'cần ít nhất 1 SKU đã lên cả 2 sàn (đồng bộ catalog trước)').toBeTruthy()
  return item!
}

/** Khách đăng nhập, lấy mã OMNI, buyer Shopee gõ mã trong chat, khách xác nhận liên kết (US-22). */
async function linkShopee(browser: Browser, party: Party): Promise<Page> {
  const page = await browser.newPage()
  await customerLogin(page, party.email, '/account/link')
  await page.goto('/account/link')
  await page.getByRole('button', { name: 'Lấy mã liên kết' }).click()
  const code = (await page.locator('output.link-code').textContent())!.trim()
  const response = await page.request.post(`${SHOPEE_SIM}/api/simulator/shopee/webchat`, {
    data: { from_id: Number(party.shopeeBuyer), from_user_name: `ui38-${party.shopeeBuyer}`, text: code, deliver: true },
  })
  expect(response.ok()).toBeTruthy()
  const request = page.locator('.link-request', { hasText: 'Liên kết tài khoản' })
  await expect(request).toBeVisible({ timeout: 20_000 })
  await request.getByRole('checkbox').check()
  await request.getByRole('button', { name: 'Xác nhận liên kết' }).click()
  await expect(page.getByText(/Đã liên kết tài khoản Shopee/)).toBeVisible()
  return page
}

/** Đơn Shopee của khách (người nhận "Buyer <tiktokBuyer>", SĐT có 3 số cuối trùng) và đơn TikTok cùng SKU. */
async function placeMatchingOrders(request: APIRequestContext, party: Party, item: ShopeeItem) {
  const shopee = await request.post(`${SHOPEE_SIM}/api/simulator/shopee/orders`, {
    data: {
      buyer_user_id: Number(party.shopeeBuyer), buyer_username: `ui38-${party.shopeeBuyer}`,
      recipient_name: `Buyer ${party.tiktokBuyer}`, recipient_phone: `0912345${tail(party.tiktokBuyer)}`,
      item_list: [{ item_id: item.item_id, item_sku: item.item_sku, item_name: item.item_name, quantity: 1, price: 100_000 }],
      deliver: true,
    },
  })
  expect(shopee.ok(), await shopee.text()).toBeTruthy()
  const tiktok = await request.post(`${TIKTOK_SIM}/sim/orders`, {
    data: { buyer_user_id: party.tiktokBuyer, items: [{ seller_sku: item.item_sku, quantity: 1 }] },
  })
  expect(tiktok.ok(), await tiktok.text()).toBeTruthy()
  return { shopee: await shopee.json() as { order_sn: string }, tiktok: await tiktok.json() as { id: string } }
}

/** Huỷ đơn Shopee qua API admin của hub (pusher Shopee gửi cancel_order, tồn hub cộng lại). */
async function cancelShopeeOrder(request: APIRequestContext, orderSn: string) {
  const page = await adminApi<{ items: { id: number; externalOrderId: string; status: string }[] }>(
    request, 'GET', '/api/admin/orders?channel=SHOPEE&size=50')
  const order = page.items.find((o) => o.externalOrderId === orderSn)
  if (order && order.status !== 'CANCELLED') {
    await adminApi(request, 'POST', `/api/admin/orders/${order.id}/cancel`, { reason: 'CUSTOMER_REQUEST' }).catch(() => undefined)
  }
}

async function customerId(request: APIRequestContext, email: string): Promise<number> {
  const rows = await adminApi<{ id: number; email: string }[]>(request, 'GET', `/api/admin/identities/customers?q=${encodeURIComponent(email)}`)
  return rows.find((r) => r.email === email)!.id
}

let customerA: Page
let item: ShopeeItem
const created: { tiktokOrders: string[]; shopeeOrders: string[] } = { tiktokOrders: [], shopeeOrders: [] }

test.beforeAll(async ({ browser, request }) => {
  item = await sharedItem(request)
  customerA = await linkShopee(browser, partyA)
  const orders = await placeMatchingOrders(request, partyA, item)
  created.tiktokOrders.push(orders.tiktok.id)
  created.shopeeOrders.push(orders.shopee.order_sn)
  // Hub nhận đủ 2 đơn (webhook / push) rồi mới tính gợi ý.
  await eventually(async () => {
    const page = await adminApi<{ items: { channel: string }[] }>(request, 'GET', '/api/admin/orders?size=20')
    return page.items.length > 0
  }, 15_000, 'hub có đơn')
})

test.afterAll(async ({ request }) => {
  // Trả tồn: huỷ các đơn vừa đặt (hub nhận webhook / push CANCELLED và cộng lại tồn).
  for (const id of created.tiktokOrders) {
    await request.post(`${TIKTOK_SIM}/sim/orders/${id}/status`, { data: { status: 'CANCELLED' } }).catch(() => undefined)
  }
  for (const sn of created.shopeeOrders) await cancelShopeeOrder(request, sn)
})

test('TC-38-01 "Tính gợi ý" cho khách A ra gợi ý TikTok chờ duyệt', async ({ page, request }) => {
  const id = await customerId(request, partyA.email)
  await adminLogin(page, `/admin/identities?tab=customers&customer=${id}`)
  await page.getByRole('button', { name: 'Tính gợi ý' }).click()
  await expect(page.getByRole('status')).toContainText(/Đã tính lại gợi ý: [1-9]\d* gợi ý đang chờ/)
  const item = page.locator('.identity-suggestion-list li', { hasText: partyA.tiktokBuyer })
  await expect(item).toContainText('TikTok Shop')
  await expect(item.locator('.badge')).toHaveText('Chờ duyệt')
})

test('TC-38-02, 03, 11 so sánh 2 cột (SĐT che), duyệt kèm ghi chú', async ({ page }) => {
  await adminLogin(page, '/admin/identities?tab=suggestions')
  const row = page.locator('tr', { hasText: partyA.tiktokBuyer })
  await row.getByRole('button', { name: 'So sánh' }).click()
  const panel = page.locator('.identity-compare')
  await expect(panel.getByRole('heading', { name: `Khách ${partyA.email}` })).toBeVisible()
  await expect(panel.getByRole('heading', { name: 'Tài khoản được gợi ý' })).toBeVisible()
  // SĐT chỉ hiện 3 số cuối.
  for (const phone of await panel.locator('dt:text-is("SĐT") + dd').allTextContents()) {
    if (phone !== '—') expect(phone).not.toMatch(/\d{4,}/)
  }
  // TC-38-11: 1280 px không kéo ngang, 2 cột nằm cạnh nhau.
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true)
  const tops = await panel.locator('.identity-compare-grid > div').evaluateAll((els) => els.map((e) => Math.round(e.getBoundingClientRect().top)))
  expect(new Set(tops).size).toBe(1)

  await panel.getByLabel('Ghi chú (lưu vào nhật ký)').fill('cùng tên, cùng quận')
  await panel.getByRole('button', { name: 'Duyệt gộp' }).click()
  await expect(page.getByText(/Đã duyệt gợi ý TikTok Shop/)).toBeVisible()
  await page.getByRole('group', { name: 'Lọc theo trạng thái' }).getByRole('button', { name: 'Đã duyệt, chờ khách' }).click()
  await expect(page.locator('tr', { hasText: partyA.tiktokBuyer }).locator('.badge')).toHaveText('Đã duyệt, chờ khách')
})

test('TC-38-04, 05 khách thấy "đã kiểm tra", đồng ý thì TikTok vào danh sách, có đơn TikTok', async () => {
  await customerA.goto('/account/data')
  const before = Number((await customerA.locator('dt:text-is("Đơn hàng") + dd').textContent())!.replace(/\D/g, ''))
  await expect(customerA.locator('.data-row', { hasText: 'TikTok' })).toHaveCount(0)

  await customerA.goto('/account/link')
  const card = customerA.locator('.link-suggestions .link-request', { hasText: 'TikTok Shop' })
  await expect(card.locator('.link-suggestion-reviewed')).toHaveText('Nhân viên shop đã kiểm tra gợi ý này.')
  await card.getByRole('checkbox').check()
  await card.getByRole('button', { name: 'Đúng, liên kết' }).click()
  await expect(customerA.getByText(/Đã liên kết tài khoản TikTok Shop/)).toBeVisible()

  await customerA.goto('/account/data')
  await expect(customerA.locator('.data-row', { hasText: 'TikTok' })).toBeVisible()
  const after = Number((await customerA.locator('dt:text-is("Đơn hàng") + dd').textContent())!.replace(/\D/g, ''))
  expect(after).toBeGreaterThan(before)
})

test('TC-38-06, 07, 08 admin tách liên kết TikTok; khách mất TikTok, bot không còn nhận ra', async ({ page, request }) => {
  const id = await customerId(request, partyA.email)
  await adminLogin(page, `/admin/identities?tab=customers&customer=${id}`)
  // Bảng đầu của khách là "Tài khoản đã liên kết" (bảng nhật ký bên dưới cũng có chữ TikTok Shop).
  const linked = page.locator('.identity-customer table').first()
  const row = linked.locator('tbody tr', { hasText: 'TikTok Shop' })
  await row.getByRole('button', { name: 'Tách…' }).click()
  await row.getByLabel('Lý do tách (lưu vào nhật ký)').fill('khách báo không phải tài khoản của mình')
  await row.getByRole('button', { name: 'Tách liên kết' }).click()
  await expect(page.getByRole('status')).toContainText('Đã tách TikTok Shop')
  await expect(linked.locator('tbody tr', { hasText: 'TikTok Shop' })).toHaveCount(0)
  await expect(linked.locator('tbody tr', { hasText: 'Shopee' })).toBeVisible()

  // TC-38-07
  await customerA.goto('/account/data')
  await expect(customerA.locator('.data-row', { hasText: 'TikTok' })).toHaveCount(0)
  await customerA.goto('/account/link')
  await expect(customerA.locator('.link-suggestions .link-request', { hasText: 'TikTok Shop' })).toHaveCount(0)

  // TC-38-08: hội thoại TikTok của buyer đó không còn gắn khách A.
  await request.post(`${TIKTOK_SIM}/sim/buyer/messages`, { data: { buyer_user_id: partyA.tiktokBuyer, text: 'shop ơi', wait_ms: 30_000 } })
  const conv = await eventually(async () => {
    const list = await adminApi<{ items: { channelUserId: string; customerId: number | null }[] }>(request, 'GET', '/api/conversations?channel=TIKTOK&size=50')
    return list.items.find((c) => c.channelUserId === partyA.tiktokBuyer) ?? null
  }, 20_000, 'hội thoại TikTok của buyer')
  expect(conv.customerId).toBeNull()
})

test('TC-38-09 nhật ký có "Duyệt gợi ý" và "Tách liên kết" của admin, đúng ghi chú', async ({ page }) => {
  await adminLogin(page, '/admin/identities?tab=audit')
  const rows = page.locator('tbody tr', { hasText: partyA.email })
  await expect(rows.filter({ hasText: 'Duyệt gợi ý' }).filter({ hasText: 'cùng tên, cùng quận' })).toContainText('admin')
  await expect(rows.filter({ hasText: 'Tách liên kết' }).filter({ hasText: 'khách báo không phải tài khoản của mình' })).toContainText('admin')
})

test('TC-38-10 bác gợi ý của khách B: khách không thấy, chip "Đã bác" có dòng đó', async ({ browser, page, request }) => {
  const customerB = await linkShopee(browser, partyB)
  const orders = await placeMatchingOrders(request, partyB, item)
  created.tiktokOrders.push(orders.tiktok.id)
  created.shopeeOrders.push(orders.shopee.order_sn)
  const id = await customerId(request, partyB.email)
  await eventually(async () => {
    const d = await adminApi<{ suggestions: { buyerExternalId: string }[] }>(request, 'POST', `/api/admin/identities/customers/${id}/scan`)
    return d.suggestions.some((s) => s.buyerExternalId === partyB.tiktokBuyer)
  }, 20_000, 'gợi ý TikTok của khách B')

  await adminLogin(page, '/admin/identities?tab=suggestions')
  const row = page.locator('tr', { hasText: partyB.tiktokBuyer })
  await row.getByRole('button', { name: 'So sánh' }).click()
  await page.locator('.identity-compare').getByRole('button', { name: 'Bác, khác người' }).click()
  await expect(page.getByText(/Đã bác gợi ý TikTok Shop/)).toBeVisible()
  await page.getByRole('group', { name: 'Lọc theo trạng thái' }).getByRole('button', { name: 'Đã bác' }).click()
  await expect(page.locator('tr', { hasText: partyB.tiktokBuyer }).locator('.badge')).toHaveText('Đã bác')

  await customerB.goto('/account/link')
  await expect(customerB.getByRole('heading', { name: 'Liên kết tài khoản sàn' }).first()).toBeVisible()
  await expect(customerB.locator('.link-suggestions .link-request', { hasText: 'TikTok Shop' })).toHaveCount(0)
})
