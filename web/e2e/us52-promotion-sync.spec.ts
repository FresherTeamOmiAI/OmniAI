import { expect, test, type APIRequestContext, type Page } from '@playwright/test'
import { RUN, TIKTOK_SIM, adminApi, adminLogin, eventually } from './support'

// US-52 mục B: khuyến mãi kênh TIKTOK tạo / sửa / tắt / bật / hết hạn trên màn admin → activity trên simulator TikTok
// (docs/testcases/US-52.md). Cuối file xoá mọi khuyến mãi đã tạo.
test.describe.configure({ mode: 'serial' })

interface SyncView { promotionId: number; channel: string; desired: 'LIVE' | 'OFF'; status: string; externalId: string | null; lastError: string | null }
interface Activity { activity_id: string; title: string; activity_type: string; status: string; end_time: number; products: { seller_sku: string; activity_price_amount: string }[] }
interface Promo { id: number; name: string; channel: string; type: string; items: { sku: string }[]; status: string }

const created: number[] = []
let sku: string
let listPrice: number

/** SKU đã lên TikTok, chưa nằm trong flash sale TIKTOK nào (mỗi SKU 1 flash sale / kênh / thời điểm). */
async function pickSku(request: APIRequestContext) {
  const onTiktok = (await (await request.get(`${TIKTOK_SIM}/sim/products`)).json() as { status: string; skus: { seller_sku: string }[] }[])
    .filter((p) => p.status === 'ACTIVATE').flatMap((p) => p.skus.map((s) => s.seller_sku))
  const busy = new Set((await adminApi<{ items: Promo[] }>(request, 'GET', '/api/admin/promotions?channel=TIKTOK&size=100')).items
    .filter((p) => p.type === 'FLASH_SALE' && p.status !== 'EXPIRED').flatMap((p) => p.items.map((i) => i.sku)))
  for (const candidate of onTiktok.filter((s) => !busy.has(s)).slice(0, 20)) {
    const product = (await adminApi<{ items: { sku: string; prices: Record<string, number> }[] }>(
      request, 'GET', `/api/admin/products?q=${candidate}&size=5`)).items.find((p) => p.sku === candidate)
    if (product?.prices.TIKTOK) return { sku: candidate, price: product.prices.TIKTOK }
  }
  throw new Error('Không có SKU nào đã lên TikTok mà chưa có flash sale (đồng bộ catalog TikTok trước)')
}

/** "YYYY-MM-DDTHH:mm" giờ VN cho input datetime-local, cách bây giờ `minutes` phút (làm tròn lên phút). */
function vnLocal(minutes: number): string {
  const d = new Date(Math.ceil((Date.now() + minutes * 60_000) / 60_000) * 60_000)
  return d.toLocaleString('sv-SE', { timeZone: 'Asia/Ho_Chi_Minh' }).slice(0, 16).replace(' ', 'T')
}

const syncOf = async (request: APIRequestContext, id: number) =>
  (await adminApi<SyncView[]>(request, 'GET', `/api/admin/sync/promotions?ids=${id}`))[0] ?? null
const activities = async (request: APIRequestContext) => await (await request.get(`${TIKTOK_SIM}/sim/promotions`)).json() as Activity[]
const activity = async (request: APIRequestContext, id: string | null) => (await activities(request)).find((a) => a.activity_id === id)

async function createPromotion(page: Page, request: APIRequestContext, opts: {
  name: string; channel: string; type: 'FLASH_SALE' | 'VOUCHER'; start: string; end: string; salePrice?: number; voucher?: string
}): Promise<number> {
  await page.getByRole('button', { name: 'Thêm khuyến mãi' }).first().click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel(opts.type === 'VOUCHER' ? /^Voucher:/ : /^Flash sale:/).check()
  await dialog.getByLabel('Kênh').selectOption(opts.channel)
  await dialog.getByLabel('Tên khuyến mãi').fill(opts.name)
  await dialog.getByLabel('Bắt đầu').fill(opts.start)
  await dialog.getByLabel('Kết thúc').fill(opts.end)
  if (opts.type === 'VOUCHER') {
    await dialog.getByLabel('Mã voucher').fill(opts.voucher!)
    await dialog.getByLabel('Giảm (VNĐ)').fill('20000')
  } else {
    await dialog.getByLabel('SKU 1').fill(sku)
    await dialog.getByLabel('Giá sale (VNĐ)').fill(String(opts.salePrice))
  }
  await dialog.getByRole('button', { name: 'Thêm khuyến mãi' }).click()
  await expect(dialog).toBeHidden()
  const id = await eventually(async () => (await adminApi<{ items: Promo[] }>(request, 'GET', '/api/admin/promotions?size=100'))
    .items.find((p) => p.name === opts.name)?.id, 10_000, `khuyến mãi ${opts.name}`)
  created.push(id)
  return id
}

const row = (page: Page, name: string) => page.locator('tbody tr', { hasText: name })

test.beforeAll(async ({ request }) => {
  const picked = await pickSku(request)
  sku = picked.sku
  listPrice = picked.price
})

test.afterAll(async ({ request }) => {
  for (const id of created) await adminApi(request, 'DELETE', `/api/admin/promotions/${id}`).catch(() => undefined)
})

const flashName = `UI flash ${RUN}`
let flashId: number
let firstActivity: string

test('TC-52-01 flash sale TIKTOK: activity FLASHSALE "<tên> #<id>", NOT_START, đúng giá sale; dòng đồng bộ SYNCED', async ({ page, request }) => {
  await adminLogin(page, '/admin/promotions')
  const sale = Math.floor(listPrice * 0.8 / 1000) * 1000
  flashId = await createPromotion(page, request, { name: flashName, channel: 'TIKTOK', type: 'FLASH_SALE', start: vnLocal(60), end: vnLocal(180), salePrice: sale })
  const synced = await eventually(async () => {
    const s = await syncOf(request, flashId)
    return s?.status === 'SYNCED' ? s : null
  }, 10_000, 'SYNCED trong 10 s')
  const a = (await activity(request, synced.externalId))!
  expect(a.activity_type).toBe('FLASHSALE')
  expect(a.title).toBe(`${flashName} #${flashId}`)
  expect(a.status).toBe('NOT_START')
  expect(a.products.find((p) => p.seller_sku === sku)?.activity_price_amount).toBe(String(sale))
  firstActivity = synced.externalId!
})

test('TC-52-02 sửa giờ kết thúc + giá sale: cùng activity_id, đổi end_time và giá', async ({ page, request }) => {
  await adminLogin(page, '/admin/promotions?channel=TIKTOK')
  await row(page, flashName).getByRole('button', { name: 'Sửa' }).click()
  const dialog = page.getByRole('dialog')
  const before = (await activity(request, firstActivity))!
  const sale = Math.floor(listPrice * 0.7 / 1000) * 1000
  await dialog.getByLabel('Kết thúc').fill(vnLocal(240))
  await dialog.getByLabel('Giá sale (VNĐ)').fill(String(sale))
  await dialog.getByRole('button', { name: 'Lưu thay đổi' }).click()
  await expect(dialog).toBeHidden()
  const after = await eventually(async () => {
    const a = await activity(request, firstActivity)
    return a && a.end_time !== before.end_time && a.products.some((p) => p.activity_price_amount === String(sale)) ? a : null
  }, 10_000, 'activity đổi giờ + giá')
  expect(after.activity_id).toBe(firstActivity)
  expect((await syncOf(request, flashId))!.externalId).toBe(firstActivity)
})

test('TC-52-03 tắt: activity DEACTIVATED, dòng đồng bộ OFF / SYNCED', async ({ page, request }) => {
  await adminLogin(page, '/admin/promotions?channel=TIKTOK')
  await row(page, flashName).getByRole('button', { name: 'Tắt' }).click()
  await expect(row(page, flashName).locator('.badge')).toHaveText('Đã tắt')
  await expect.poll(async () => (await activity(request, firstActivity))!.status, { timeout: 10_000 }).toBe('DEACTIVATED')
  await expect.poll(async () => { const s = await syncOf(request, flashId); return `${s?.desired}/${s?.status}` }).toBe('OFF/SYNCED')
})

test('TC-52-04 bật lại: tạo activity mới, externalId mới', async ({ page, request }) => {
  await adminLogin(page, '/admin/promotions?channel=TIKTOK')
  await row(page, flashName).getByRole('button', { name: 'Bật' }).click()
  const s = await eventually(async () => {
    const v = await syncOf(request, flashId)
    return v?.desired === 'LIVE' && v.status === 'SYNCED' && v.externalId !== firstActivity ? v : null
  }, 10_000, 'activity mới')
  expect((await activity(request, s.externalId))!.status).toBe('NOT_START')
  // Tắt để TC-52-05 dùng lại SKU.
  await adminApi(request, 'PATCH', `/api/admin/promotions/${flashId}/enabled`, { enabled: false })
})

test('TC-52-05 hết hạn: ≤ 10 s sau giờ kết thúc hub gửi Deactivate', async ({ page, request }) => {
  test.setTimeout(6 * 60_000)
  const name = `UI ngắn ${RUN}`
  await adminLogin(page, '/admin/promotions')
  const start = vnLocal(1)
  const end = vnLocal(3)
  const id = await createPromotion(page, request, { name, channel: 'TIKTOK', type: 'FLASH_SALE', start, end, salePrice: Math.floor(listPrice * 0.9 / 1000) * 1000 })
  const synced = await eventually(async () => { const s = await syncOf(request, id); return s?.status === 'SYNCED' ? s : null }, 10_000, 'SYNCED')
  const endsAt = new Date(`${end}:00+07:00`).getTime()
  await page.waitForTimeout(Math.max(0, endsAt - Date.now()))
  const off = await eventually(async () => { const s = await syncOf(request, id); return s?.desired === 'OFF' && s.status === 'SYNCED' ? s : null }, 20_000, 'OFF sau khi hết hạn')
  expect(off.externalId).toBe(synced.externalId)
  expect(['DEACTIVATED', 'EXPIRED']).toContain((await activity(request, synced.externalId))!.status)
})

test('TC-52-06 voucher TIKTOK: UNSUPPORTED, nêu TikTok không có API tạo voucher, không có activity mới', async ({ page, request }) => {
  const count = (await activities(request)).length
  await adminLogin(page, '/admin/promotions')
  const id = await createPromotion(page, request, {
    name: `UI voucher ${RUN}`, channel: 'TIKTOK', type: 'VOUCHER', start: vnLocal(60), end: vnLocal(120), voucher: `UI${RUN}`.toUpperCase().slice(0, 20),
  })
  const s = await eventually(async () => { const v = await syncOf(request, id); return v?.status === 'UNSUPPORTED' ? v : null }, 10_000, 'UNSUPPORTED')
  expect(s.lastError).toMatch(/voucher/i)
  expect((await activities(request)).length).toBe(count)
})

test('TC-52-07 khuyến mãi kênh WEB không có dòng đồng bộ', async ({ page, request }) => {
  await adminLogin(page, '/admin/promotions')
  const id = await createPromotion(page, request, {
    name: `UI web ${RUN}`, channel: 'WEB', type: 'VOUCHER', start: vnLocal(60), end: vnLocal(120), voucher: `W${RUN}`.toUpperCase().slice(0, 20),
  })
  await page.waitForTimeout(2_000)
  expect(await adminApi<SyncView[]>(request, 'GET', `/api/admin/sync/promotions?ids=${id}`)).toEqual([])
})
