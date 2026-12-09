import { expect, test, type APIRequestContext, type Page } from '@playwright/test'
import { BACKEND, RUN, SHOPEE_SIM, TIKTOK_SIM, adminApi, adminAuth, adminLogin, eventually } from './support'

// US-53: admin xác nhận, huỷ đơn sàn (docs/testcases/US-53.md): bước 1–8 trên màn hình, T1–T3 (TikTok).
// Mỗi đơn 1 món của 1 SKU đang bán trên cả 2 sàn; cuối file huỷ hết đơn còn mở để trả tồn.
test.describe.configure({ mode: 'serial' })

interface ShopeeItem { item_id: number; item_sku: string; item_name: string; item_status: string; stock: number }
interface HubOrder { id: number; channel: string; externalOrderId: string; status: string; canConfirm: boolean; canCancel: boolean }

let item: ShopeeItem
const opened: { tiktok: string[]; shopee: string[] } = { tiktok: [], shopee: [] }

async function pickItem(request: APIRequestContext): Promise<ShopeeItem> {
  const tiktok = await (await request.get(`${TIKTOK_SIM}/sim/products`)).json() as
    { status: string; skus: { seller_sku: string; quantity: number }[] }[]
  const onTiktok = new Set(tiktok.filter((p) => p.status === 'ACTIVATE')
    .flatMap((p) => p.skus.filter((s) => s.quantity > 10).map((s) => s.seller_sku)))
  const shopee = await (await request.get(`${SHOPEE_SIM}/sim/ui/items`)).json() as ShopeeItem[]
  const found = shopee.filter((i) => i.item_status === 'NORMAL' && i.stock > 10 && onTiktok.has(i.item_sku))
  expect(found.length, 'cần SKU đã lên cả 2 sàn').toBeGreaterThan(0)
  return found[Math.floor(Math.random() * found.length)]
}

async function hubStock(request: APIRequestContext, sku: string): Promise<number> {
  const page = await adminApi<{ items: { sku: string; stock: number }[] }>(request, 'GET', `/api/admin/products?q=${sku}&size=5`)
  return page.items.find((p) => p.sku === sku)!.stock
}

async function placeTiktok(request: APIRequestContext): Promise<string> {
  const r = await request.post(`${TIKTOK_SIM}/sim/orders`, {
    data: { buyer_user_id: `ui53-${RUN}`, items: [{ seller_sku: item.item_sku, quantity: 1 }], status: 'AWAITING_SHIPMENT' },
  })
  expect(r.ok(), await r.text()).toBeTruthy()
  const id = (await r.json() as { id: string }).id
  opened.tiktok.push(id)
  return id
}

async function placeShopee(request: APIRequestContext): Promise<string> {
  const r = await request.post(`${SHOPEE_SIM}/api/simulator/shopee/orders`, {
    data: {
      buyer_user_id: 8_300_000 + (Date.now() % 100_000), buyer_username: `ui53-${RUN}`,
      item_id: item.item_id, item_sku: item.item_sku, item_name: item.item_name, quantity: 1, price: 100_000, deliver: true,
    },
  })
  expect(r.ok(), await r.text()).toBeTruthy()
  const sn = (await r.json() as { order_sn: string }).order_sn
  opened.shopee.push(sn)
  return sn
}

async function hubOrder(request: APIRequestContext, externalId: string): Promise<HubOrder> {
  return eventually(async () => {
    const page = await adminApi<{ items: HubOrder[] }>(request, 'GET', '/api/admin/orders?size=50')
    return page.items.find((o) => o.externalOrderId === externalId) ?? null
  }, 15_000, `đơn ${externalId} về hub`)
}

const row = (page: Page, externalId: string) => page.locator('tbody tr', { has: page.locator('code', { hasText: externalId }) })
const tiktokOrder = async (request: APIRequestContext, id: string) =>
  ((await (await request.get(`${TIKTOK_SIM}/sim/orders`)).json()) as { id: string; status: string; cancellation_initiator: string }[])
    .find((o) => o.id === id)!
const shopeeOrder = async (request: APIRequestContext, sn: string) =>
  ((await (await request.get(`${SHOPEE_SIM}/sim/ui/orders`)).json()) as { order_sn: string; order_status: string }[])
    .find((o) => o.order_sn === sn)!

let shopeeSn: string
let tiktokId: string
let stockBefore: number

test.beforeAll(async ({ request }) => {
  item = await pickItem(request)
  stockBefore = await hubStock(request, item.item_sku)
  shopeeSn = await placeShopee(request)
  tiktokId = await placeTiktok(request)
  await hubOrder(request, shopeeSn)
  await hubOrder(request, tiktokId)
})

test.afterAll(async ({ request }) => {
  // Trả tồn: đơn nào còn mở thì huỷ qua hub (pusher gửi huỷ sang sàn).
  const page = await adminApi<{ items: HubOrder[] }>(request, 'GET', '/api/admin/orders?size=50').catch(() => ({ items: [] as HubOrder[] }))
  for (const o of page.items) {
    if ([...opened.tiktok, ...opened.shopee].includes(o.externalOrderId) && o.canCancel) {
      await request.post(`${BACKEND}/api/admin/orders/${o.id}/cancel`, { headers: adminAuth, data: { reason: 'CUSTOMER_REQUEST' } })
    }
  }
  await request.post(`${TIKTOK_SIM}/sim/faults`, { data: { revoked_scopes: [] } })
})

test('1. hai đơn "Chờ xác nhận", tồn hub đã trừ', async ({ page, request }) => {
  await adminLogin(page, '/admin/orders')
  for (const id of [shopeeSn, tiktokId]) await expect(row(page, id).locator('.badge')).toHaveText('Chờ xác nhận')
  await expect.poll(() => hubStock(request, item.item_sku)).toBe(stockBefore - 2)
})

test('2. lọc sàn + trạng thái lên URL, F5 giữ', async ({ page }) => {
  await adminLogin(page, '/admin/orders')
  await page.getByRole('group', { name: 'Lọc theo sàn' }).getByRole('button', { name: 'Shopee', exact: true }).click()
  await page.getByLabel('Trạng thái').selectOption('READY_TO_SHIP')
  await expect(page).toHaveURL(/channel=SHOPEE.*status=READY_TO_SHIP/)
  await expect(row(page, shopeeSn)).toBeVisible()
  await expect(row(page, tiktokId)).toHaveCount(0)
  await page.reload()
  await expect(page.getByLabel('Trạng thái')).toHaveValue('READY_TO_SHIP')
  await expect(row(page, shopeeSn)).toBeVisible()
})

test('3. xác nhận đơn Shopee: hub và simulator PROCESSED, mất nút Xác nhận', async ({ page, request }) => {
  await adminLogin(page, '/admin/orders?channel=SHOPEE')
  await row(page, shopeeSn).getByRole('button', { name: 'Xác nhận' }).click()
  await expect(page.getByRole('status')).toHaveText(`Đã xác nhận đơn ${shopeeSn} trên Shopee.`)
  await expect(row(page, shopeeSn).locator('.badge')).toHaveText('Đã xác nhận')
  await expect(row(page, shopeeSn).getByRole('button', { name: 'Xác nhận' })).toHaveCount(0)
  await expect.poll(async () => (await shopeeOrder(request, shopeeSn)).order_status).toBe('PROCESSED')
})

test('4, 5. huỷ đơn TikTok: "Thôi" không đổi gì; "Hết hàng" thì đơn mờ, sàn huỷ, tồn cộng lại', async ({ page, request }) => {
  await adminLogin(page, '/admin/orders?channel=TIKTOK')
  const r = row(page, tiktokId)
  await r.getByRole('button', { name: 'Huỷ…' }).click()
  await r.getByRole('button', { name: 'Thôi' }).click()
  await expect(r.locator('.badge')).toHaveText('Chờ xác nhận')
  expect((await tiktokOrder(request, tiktokId)).status).toBe('AWAITING_SHIPMENT')

  const before = await hubStock(request, item.item_sku)
  await r.getByRole('button', { name: 'Huỷ…' }).click()
  await r.getByLabel('Lý do huỷ').selectOption({ label: 'Hết hàng' })
  await r.getByRole('button', { name: 'Huỷ đơn' }).click()
  await expect(page.getByRole('status')).toContainText(`Đã huỷ đơn ${tiktokId} trên TikTok Shop, tồn kho đã cộng lại.`)
  await expect(r.locator('.badge')).toHaveText('Đã huỷ')
  await expect(r).toHaveClass(/row-hidden/)
  await expect.poll(async () => (await tiktokOrder(request, tiktokId)).status).toBe('CANCELLED')
  await expect.poll(() => hubStock(request, item.item_sku)).toBe(before + 1)
  // Sàn còn lại (Shopee) nhận tồn mới.
  await expect.poll(async () => {
    const items = await (await request.get(`${SHOPEE_SIM}/sim/ui/items`)).json() as ShopeeItem[]
    return items.find((i) => i.item_sku === item.item_sku)!.stock
  }, { timeout: 20_000 }).toBe(before + 1)
})

test('6. cả 2 sàn đã có pusher nên đơn nào chưa xử lý cũng có nút', async ({ request }) => {
  const page = await adminApi<{ items: HubOrder[] }>(request, 'GET', '/api/admin/orders?status=READY_TO_SHIP&size=5')
  for (const o of page.items) expect(o.canConfirm, `${o.channel} ${o.externalOrderId}`).toBe(true)
})

test('T1. xác nhận đơn TikTok: AWAITING_COLLECTION, hub gọi Get Order rồi Ship Package', async ({ page, request }) => {
  const id = await placeTiktok(request)
  await hubOrder(request, id)
  // Log API của simulator chỉ giữ 500 dòng mới nhất và job đánh giá gọi GET reviews cho từng sản phẩm, nên gom log
  // liên tục trong lúc xác nhận thay vì đọc 1 lần sau đó.
  const seen = new Map<number, string>()
  // Chỉ tính lời gọi sau lúc bấm (lúc đơn mới về, hub cũng gọi Get Order).
  await adminLogin(page, '/admin/orders?channel=TIKTOK')
  const existing = await (await request.get(`${TIKTOK_SIM}/sim/ui/api-calls?after=0`)).json() as { id: number }[]
  let after = Math.max(0, ...existing.map((c) => c.id))
  let collecting = true
  const collect = (async () => {
    while (collecting) {
      const fresh = await (await request.get(`${TIKTOK_SIM}/sim/ui/api-calls?after=${after}`)).json() as { id: number; method: string; path: string }[]
      for (const c of fresh) seen.set(c.id, `${c.method} ${c.path}`)
      after = Math.max(after, ...fresh.map((c) => c.id))
      await new Promise((r) => setTimeout(r, 200))
    }
  })()
  await row(page, id).getByRole('button', { name: 'Xác nhận' }).click()
  await expect(page.getByRole('status')).toHaveText(`Đã xác nhận đơn ${id} trên TikTok Shop.`)
  await expect(row(page, id).locator('.badge')).toHaveText('Đã xác nhận')
  await expect.poll(async () => (await tiktokOrder(request, id)).status).toBe('AWAITING_COLLECTION')
  collecting = false
  await collect
  const paths = [...seen.values()]
  expect(paths.some((p) => p.startsWith('GET /order/202507/orders')), paths.filter((p) => !p.includes('reviews')).join(' | ')).toBe(true)
  expect(paths.some((p) => /^POST \/fulfillment\/202309\/packages\/[^/]+\/ship/.test(p))).toBe(true)
})

test('T2. huỷ "Khách yêu cầu huỷ": simulator CANCELLED bởi SELLER, tồn hub cộng đúng 1 lần', async ({ page, request }) => {
  const id = await placeTiktok(request)
  await hubOrder(request, id)
  const before = await hubStock(request, item.item_sku)
  await adminLogin(page, '/admin/orders?channel=TIKTOK')
  const r = row(page, id)
  await r.getByRole('button', { name: 'Huỷ…' }).click()
  await r.getByLabel('Lý do huỷ').selectOption({ label: 'Khách yêu cầu huỷ' })
  await r.getByRole('button', { name: 'Huỷ đơn' }).click()
  await expect(r.locator('.badge')).toHaveText('Đã huỷ')
  await expect.poll(async () => (await tiktokOrder(request, id)).cancellation_initiator).toBe('SELLER')
  await expect.poll(() => hubStock(request, item.item_sku)).toBe(before + 1)
  // Webhook CANCELLED về sau không cộng thêm.
  await page.waitForTimeout(3_000)
  expect(await hubStock(request, item.item_sku)).toBe(before + 1)
})

test('7. sàn không nhận (thu quyền fulfillment): báo lỗi, trạng thái giữ nguyên', async ({ page, request }) => {
  const id = await placeTiktok(request)
  await hubOrder(request, id)
  await request.post(`${TIKTOK_SIM}/sim/faults`, { data: { revoked_scopes: ['seller.fulfillment.basic'] } })
  try {
    await adminLogin(page, '/admin/orders?channel=TIKTOK')
    await row(page, id).getByRole('button', { name: 'Xác nhận' }).click()
    await expect(page.getByRole('alert')).toBeVisible()
    await expect(row(page, id).locator('.badge')).toHaveText('Chờ xác nhận')
    expect((await tiktokOrder(request, id)).status).toBe('AWAITING_SHIPMENT')
  } finally {
    await request.post(`${TIKTOK_SIM}/sim/faults`, { data: { revoked_scopes: [] } })
  }
})

test('T3. TikTok hết hạn cả refresh token: Xác nhận báo sàn không nhận, trạng thái giữ nguyên', async ({ page, request }) => {
  const id = await placeTiktok(request)
  await hubOrder(request, id)
  await request.post(`${TIKTOK_SIM}/sim/tokens/expire?kind=refresh`)
  try {
    await adminLogin(page, '/admin/orders?channel=TIKTOK')
    await row(page, id).getByRole('button', { name: 'Xác nhận' }).click()
    await expect(page.getByRole('alert')).toBeVisible()
    await expect(row(page, id).locator('.badge')).toHaveText('Chờ xác nhận')
  } finally {
    // Ủy quyền lại như seller bấm Đồng ý (bench.yml cũng làm vậy).
    const { authorizeUrl } = await adminApi<{ authorizeUrl: string }>(request, 'GET', '/api/admin/channels/tiktok/authorize')
    const approved = await request.get(authorizeUrl.replace('/oauth/authorize?', '/oauth/authorize/approve?'))
    expect(approved.ok()).toBeTruthy()
  }
})

test('8. màn 390 px: bảng cuộn trong khung, trang không cuộn ngang', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 800 })
  await adminLogin(page, '/admin/orders')
  await expect(page.locator('tbody tr').first()).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true)
  const wrap = page.locator('.table-wrap')
  expect(await wrap.evaluate((el) => el.scrollWidth > el.clientWidth)).toBe(true)
})
