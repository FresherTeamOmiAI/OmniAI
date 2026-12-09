import { expect, test, type APIRequestContext, type Page } from '@playwright/test'
import { RUN, TIKTOK_SIM, adminApi, adminLogin, eventually } from './support'

// US-54 mục B: trạng thái duyệt sản phẩm TikTok (docs/testcases/US-54.md). Từ T-54.4 hub kiểm luật kênh TRƯỚC khi đẩy,
// nên mô tả có link + SĐT không còn tới được sàn (TC-54-02 kiểm điều đó); sàn từ chối được tạo bằng "Ép từ chối" (TC-54-06).
test.describe.configure({ mode: 'serial' })

interface SimProduct { id: string; title: string; status: string; audit?: { status: string }; audit_failed_reasons?: { reasons: string[] }[]; skus: { seller_sku: string }[] }
interface HubProduct { id: number; sku: string; description: string | null }

let target: SimProduct
let hub: HubProduct
const REASON = `Ảnh sản phẩm không rõ (${RUN})`

/** Mã thông báo webhook đã gửi. Log simulator giữ tối đa 500 dòng nên so theo mã, không so độ dài. */
const deliveryIds = async (request: APIRequestContext) =>
  new Map(((await (await request.get(`${TIKTOK_SIM}/sim/deliveries`)).json()) as { tts_notification_id: string; event_type: string }[])
    .map((d) => [d.tts_notification_id, d.event_type]))

const simProducts = async (request: APIRequestContext) => await (await request.get(`${TIKTOK_SIM}/sim/products`)).json() as SimProduct[]
const simProduct = async (request: APIRequestContext) => (await simProducts(request)).find((p) => p.id === target.id)!

async function hubProduct(request: APIRequestContext, sku: string): Promise<HubProduct> {
  return (await adminApi<{ items: HubProduct[] }>(request, 'GET', `/api/admin/products?q=${sku}&size=5`)).items.find((p) => p.sku === sku)!
}

/** Sửa mô tả trên màn admin sản phẩm (đi qua form như admin thật). */
async function editDescription(page: Page, sku: string, description: string) {
  await adminLogin(page, '/admin/products')
  await page.getByPlaceholder('Tìm theo SKU hoặc tên…').fill(sku)
  await page.getByRole('button', { name: 'Tìm', exact: true }).click()
  const row = page.locator('tbody tr', { hasText: sku })
  await row.getByRole('button', { name: 'Sửa' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('Mô tả').fill(description)
  await dialog.getByRole('button', { name: 'Lưu thay đổi' }).click()
  await expect(dialog).toBeHidden()
  return row
}

async function openSimProduct(page: Page) {
  await page.goto(`${TIKTOK_SIM}/ui`)
  await page.getByRole('tab', { name: /Sản phẩm/ }).click()
  await page.locator('#productSearch').fill(target.id)
  await page.locator(`#productGrid article[data-id="${target.id}"]`).click()
  await expect(page.locator('#detail')).toBeVisible()
}

test.beforeAll(async ({ request }) => {
  const all = await simProducts(request)
  target = all.find((p) => p.status === 'ACTIVATE' && p.audit?.status === 'APPROVED' && p.skus.length === 1)!
  expect(target, 'cần 1 sản phẩm đã lên TikTok').toBeTruthy()
  hub = await hubProduct(request, target.skus[0].seller_sku)
})

test.afterAll(async ({ browser, request }) => {
  // Trả mô tả gốc + ép duyệt để sản phẩm bán lại bình thường.
  const page = await browser.newPage()
  await editDescription(page, hub.sku, hub.description ?? '').catch(() => undefined)
  await request.post(`${TIKTOK_SIM}/sim/products/${target.id}/audit`, { data: { status: 'APPROVED', reasons: [] } })
})

test('TC-54-01 hub đẩy mô tả sạch: AUDITING rồi APPROVED, có webhook PRODUCT_AUDIT_STATUS_CHANGE', async ({ page, request }) => {
  const hooks = await deliveryIds(request)
  const seen = new Set<string>()
  let watching = true
  const watch = (async () => {
    while (watching) {
      const p = await simProduct(request)
      if (p.audit?.status) seen.add(p.audit.status)
      await new Promise((r) => setTimeout(r, 100))
    }
  })()
  await editDescription(page, hub.sku, `${hub.description ?? ''} Dùng hằng ngày (${RUN}).`.trim())
  await eventually(async () => seen.has('AUDITING') && (await simProduct(request)).audit?.status === 'APPROVED', 20_000, 'AUDITING rồi APPROVED')
  watching = false
  await watch
  // Webhook được ghi log bất đồng bộ ngay sau khi trạng thái đổi: chờ tối đa 10 s.
  await expect.poll(async () => [...(await deliveryIds(request)).entries()]
    .some(([id, type]) => !hooks.has(id) && type === 'PRODUCT_AUDIT_STATUS_CHANGE'), { timeout: 10_000 }).toBe(true)

  const sim = await page.context().newPage()
  await sim.goto(`${TIKTOK_SIM}/ui`)
  await sim.getByRole('tab', { name: /Sản phẩm/ }).click()
  await sim.locator('#productSearch').fill(target.id)
  await expect(sim.locator(`#productGrid article[data-id="${target.id}"]`)).toContainText('duyệt: APPROVED')
})

test('TC-54-02 mô tả có link + SĐT: hub chặn trước khi đẩy, ô đồng bộ TikTok báo lỗi luật', async ({ page, request }) => {
  const row = await editDescription(page, hub.sku, `Mua tại https://shop.example.vn, gọi 0912 345 678 (${RUN})`)
  const cell = row.locator('.sync-item', { hasText: 'TikTok' })
  await expect(cell).toContainText('Lỗi', { timeout: 20_000 })
  await cell.click()
  await expect(page.locator('.sync-detail .sync-error').first()).toContainText(/no-external-link|link/i)
  // Sàn không nhận bản có link: mô tả trên simulator vẫn là bản sạch.
  expect(((await simProducts(request)).find((p) => p.id === target.id) as unknown as { description: string }).description).not.toContain('shop.example.vn')
  // Trả lại mô tả sạch để các TC sau dùng, chờ hub đẩy xong và sàn duyệt lại (tránh đè lên "Ép từ chối" của TC-54-06).
  await editDescription(page, hub.sku, hub.description ?? '')
  await eventually(async () => {
    const rows = await adminApi<{ channel: string; aspect: string; status: string }[]>(request, 'GET', `/api/admin/sync/products/by-ids?ids=${hub.id}`)
    const synced = rows.find((r) => r.channel === 'TIKTOK' && r.aspect === 'PRODUCT')?.status === 'SYNCED'
    return synced && (await simProduct(request)).audit?.status === 'APPROVED'
  }, 30_000, 'hub đẩy bản sạch và sàn duyệt lại')
})

test('TC-54-06 "Ép từ chối" có lý do: FAILED đúng lý do', async ({ page, request }) => {
  await openSimProduct(page)
  page.once('dialog', (d) => d.accept(REASON))
  await page.locator('#detail').getByRole('button', { name: 'Ép từ chối' }).click()
  await expect.poll(async () => (await simProduct(request)).audit?.status).toBe('FAILED')
  const p = await simProduct(request)
  expect(p.status).toBe('FAILED')
  expect(p.audit_failed_reasons?.flatMap((r) => r.reasons)).toContain(REASON)
})

test('TC-54-03 lọc "FAILED (sàn từ chối)" chỉ còn sản phẩm bị từ chối', async ({ page }) => {
  await page.goto(`${TIKTOK_SIM}/ui`)
  await page.getByRole('tab', { name: /Sản phẩm/ }).click()
  await page.locator('#productStatus').selectOption('FAILED')
  const cards = page.locator('#productGrid article')
  await expect(page.locator(`#productGrid article[data-id="${target.id}"]`)).toBeVisible()
  const statuses = await cards.evaluateAll((els) => els.map((e) => e.querySelector('.product-foot .tag')?.textContent))
  expect(new Set(statuses)).toEqual(new Set(['FAILED']))
})

test('TC-54-04 sản phẩm bị từ chối không đặt được: không có trong ô chọn SKU, POST /sim/orders → 400', async ({ page, request }) => {
  await page.goto(`${TIKTOK_SIM}/ui`)
  await page.getByRole('tab', { name: /Đơn hàng/ }).click()
  const options = await page.locator('#orderSku option').evaluateAll((els) => els.map((e) => (e as HTMLOptionElement).value))
  expect(options).not.toContain(hub.sku)
  const r = await request.post(`${TIKTOK_SIM}/sim/orders`, { data: { buyer_user_id: `ui54-${RUN}`, items: [{ seller_sku: hub.sku, quantity: 1 }] } })
  expect(r.status()).toBe(400)
})

test('TC-54-07 màn admin sản phẩm: TikTok "Bị từ chối" kèm lý do', async ({ page }) => {
  await adminLogin(page, '/admin/products')
  await page.getByPlaceholder('Tìm theo SKU hoặc tên…').fill(hub.sku)
  await page.getByRole('button', { name: 'Tìm', exact: true }).click()
  const cell = page.locator('tbody tr', { hasText: hub.sku }).locator('.sync-item', { hasText: 'TikTok' })
  await expect(cell).toContainText('Bị từ chối', { timeout: 15_000 })
  await cell.click()
  await expect(page.locator('.sync-review')).toContainText('Sàn từ chối')
  await expect(page.locator('.sync-review')).toContainText(REASON)
})

test('TC-54-05 "Ép duyệt": APPROVED, ACTIVATE, có webhook mới', async ({ page, request }) => {
  const hooks = await deliveryIds(request)
  await openSimProduct(page)
  await page.locator('#detail').getByRole('button', { name: 'Ép duyệt' }).click()
  await expect.poll(async () => { const p = await simProduct(request); return `${p.audit?.status}/${p.status}` }).toBe('APPROVED/ACTIVATE')
  await expect.poll(async () => [...(await deliveryIds(request)).keys()].some((id) => !hooks.has(id))).toBe(true)
})
