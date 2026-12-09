import { expect, test, type Page } from '@playwright/test'
import { adminApi, adminLogin } from './support'

// US-08 mục D: màn admin sản phẩm (docs/testcases/US-08.md, TC-08-40..56) + lịch sử giá (US-33), đánh giá (US-55).
// Không có xoá cứng (G-07), nên dùng 1 SKU cố định cho mọi lần chạy và ẩn nó ở cuối: DB dùng chung chỉ thêm 1 dòng đã ẩn.
// TC-08-57 (thêm kênh LAZADA bằng SQL) đổi cấu hình kênh của DB demo nên không chạy ở đây: đã có test tự động
// AdminProductApiTest cho kênh mới.
test.describe.configure({ mode: 'serial' })

const SKU = 'UIPW-SER-01'
const NAME = 'Serum thử Playwright'

const search = async (page: Page, q: string) => {
  await page.getByPlaceholder('Tìm theo SKU hoặc tên…').fill(q)
  await page.getByRole('button', { name: 'Tìm', exact: true }).click()
}
const row = (page: Page, sku: string) => page.locator('tbody tr', { has: page.locator('td', { hasText: new RegExp(`^${sku}$`) }) })

async function fillValid(page: Page, sku: string) {
  const d = page.getByRole('dialog')
  await d.getByLabel('SKU').fill(sku)
  await d.getByLabel('Thương hiệu').fill('Playwright Lab')
  await d.getByLabel('Tên sản phẩm').fill(NAME)
  await d.getByLabel('Loại sản phẩm').selectOption('serum')
  await d.getByRole('group', { name: 'Loại da phù hợp' }).getByRole('checkbox').first().check()
  await d.getByLabel('Thành phần (INCI)').fill('Aqua,Niacinamide , Glycerin')
  await d.getByLabel('Dung tích (ml)').fill('30')
  await d.getByLabel('Hạn dùng sau mở (tháng)').fill('12')
  for (const input of await d.locator('.price-group input[id^="pf-price"]').all()) await input.fill('250000')
  await d.getByLabel('Tồn kho').fill('5')
}

test('TC-08-40, 41, 42 form đăng nhập, sai mật khẩu, bảng sản phẩm có phân trang', async ({ page }) => {
  await page.goto('/admin/products')
  await expect(page.getByRole('heading', { name: 'Đăng nhập admin' })).toBeVisible()
  let browserDialog = false
  page.on('dialog', () => { browserDialog = true })
  await page.getByLabel('Tên đăng nhập').fill('admin')
  await page.getByLabel('Mật khẩu').fill('sai')
  await page.getByRole('button', { name: 'Đăng nhập' }).click()
  await expect(page.getByRole('alert')).toHaveText('Sai tài khoản hoặc mật khẩu.')
  expect(browserDialog).toBe(false)
  await adminLogin(page, '/admin/products')
  await expect(page.locator('.toolbar-count')).toHaveText(/(\d+) sản phẩm/)
  expect(Number((await page.locator('.toolbar-count').textContent())!.replace(/\D/g, ''))).toBeGreaterThanOrEqual(80)
  await expect(page.locator('tbody tr')).toHaveCount(20)
  await expect(page.getByRole('button', { name: 'Sau ›' })).toBeEnabled()
})

test('TC-08-43, 44 lọc "Đã ẩn", tìm không phân biệt hoa thường', async ({ page }) => {
  await adminLogin(page, '/admin/products')
  await page.getByLabel('Trạng thái').selectOption('false')
  await expect(page.locator('tbody tr').first()).toBeVisible()
  const badges = await page.locator('tbody tr td .badge').allTextContents()
  expect(badges.filter((b) => b === 'Đang bán')).toHaveLength(0)
  await page.getByLabel('Trạng thái').selectOption('')
  await search(page, 'cera-cle')
  await expect.poll(async () => {
    const skus = await page.locator('tbody tr td:first-child').allTextContents()
    return skus.length > 0 && skus.every((s) => s.startsWith('CERA-CLE-'))
  }).toBe(true)
})

test('TC-08-45, 46 form trống và dữ liệu sai: đếm ô lỗi, đúng 3 lỗi SKU / tên claim / INCI', async ({ page }) => {
  await adminLogin(page, '/admin/products')
  await page.getByRole('button', { name: '+ Thêm sản phẩm' }).click()
  const d = page.getByRole('dialog')
  await d.getByRole('button', { name: 'Thêm sản phẩm' }).click()
  await expect(d.locator('.form-message')).toContainText(/Chưa lưu: \d+ ô cần sửa/)
  await fillValid(page, 'serum1')
  await d.getByLabel('Tên sản phẩm').fill('Serum đặc trị mụn')
  await d.getByLabel('Thành phần (INCI)').fill('Aqua')
  await d.getByRole('button', { name: 'Thêm sản phẩm' }).click()
  await expect(d.locator('.form-message')).toContainText('Chưa lưu: 3 ô cần sửa')
  await expect(d.locator('#pf-sku')).toHaveAttribute('aria-invalid', 'true')
  await expect(d.locator('#pf-name')).toHaveAttribute('aria-invalid', 'true')
  await expect(d.locator('#pf-ingredientsInci')).toHaveAttribute('aria-invalid', 'true')
  await expect(d.locator('#pf-sku')).toBeFocused()
  await d.getByRole('button', { name: 'Huỷ' }).click()
})

test('TC-08-47..50 thêm (hoặc mở lại) SKU thử, store thấy, sửa giá web', async ({ page, browser, request }) => {
  await adminLogin(page, '/admin/products')
  const existing = (await adminApi<{ items: { sku: string; id: number; active: boolean }[] }>(request, 'GET', `/api/admin/products?q=${SKU}&size=5`))
    .items.find((p) => p.sku === SKU)
  if (!existing) {
    await page.getByRole('button', { name: '+ Thêm sản phẩm' }).click()
    await fillValid(page, SKU.toLowerCase())
    await page.getByRole('dialog').getByRole('button', { name: 'Thêm sản phẩm' }).click()
    await expect(page.getByRole('status')).toHaveText(`Đã thêm ${SKU}.`)
  } else if (!existing.active) {
    await adminApi(request, 'PATCH', `/api/admin/products/${existing.id}/active`, { active: true })
  }
  await search(page, SKU)
  await expect(row(page, SKU).locator('td > .badge')).toHaveText('Đang bán')

  // TC-08-49: form điền sẵn, SKU khoá, INCI chuẩn hoá.
  await row(page, SKU).getByRole('button', { name: 'Sửa' }).click()
  const d = page.getByRole('dialog')
  await expect(d.locator('#pf-sku')).toBeDisabled()
  await expect(d.getByLabel('Thành phần (INCI)')).toHaveValue('Aqua, Niacinamide, Glycerin')
  // TC-08-50
  const price = 199_000 + Math.floor(Math.random() * 50) * 1000
  await d.getByLabel('Giá web').fill(String(price))
  await d.getByRole('button', { name: 'Lưu thay đổi' }).click()
  await expect(page.getByRole('status')).toHaveText(`Đã lưu ${SKU}.`)
  await expect(row(page, SKU)).toContainText(price.toLocaleString('vi-VN'))

  const store = await browser.newPage()
  await store.goto('/')
  await store.getByRole('group', { name: 'Loại da' }).getByRole('button').first().click()
  const id = (await adminApi<{ items: { sku: string; id: number }[] }>(request, 'GET', `/api/admin/products?q=${SKU}&size=5`)).items.find((p) => p.sku === SKU)!.id
  await store.goto(`/products/${id}`)
  await expect(store.locator('h1.detail-title')).toHaveText(NAME)
  await expect(store.locator('main')).toContainText(price.toLocaleString('vi-VN'))
})

test('TC-08-51 SKU trùng báo ngay dưới ô SKU', async ({ page }) => {
  await adminLogin(page, '/admin/products')
  await page.getByRole('button', { name: '+ Thêm sản phẩm' }).click()
  await fillValid(page, 'CERA-CLE-01')
  await page.getByRole('dialog').getByRole('button', { name: 'Thêm sản phẩm' }).click()
  await expect(page.getByRole('dialog').locator('#pf-sku-error')).toContainText('SKU CERA-CLE-01 đã tồn tại')
})

test('TC-08-52, 53 ẩn / hiện, store theo đúng', async ({ page, request }) => {
  await adminLogin(page, '/admin/products')
  await search(page, SKU)
  await row(page, SKU).getByRole('button', { name: 'Ẩn' }).click()
  await expect(page.getByRole('status')).toContainText(`Đã ẩn ${SKU}`)
  await expect(row(page, SKU).locator('td > .badge')).toHaveText('Đã ẩn')
  const id = (await adminApi<{ items: { sku: string; id: number }[] }>(request, 'GET', `/api/admin/products?q=${SKU}&size=5`)).items.find((p) => p.sku === SKU)!.id
  const hidden = await request.get(`${process.env.BACKEND_URL ?? 'http://localhost:8080'}/api/products/${id}`)
  expect(hidden.status()).toBe(404)
  await row(page, SKU).getByRole('button', { name: 'Hiện' }).click()
  await expect(row(page, SKU).locator('td > .badge')).toHaveText('Đang bán')
})

test('TC-08-54, 55 F5 vẫn đăng nhập; tab mới phải đăng nhập lại; đăng xuất về form', async ({ page, browser }) => {
  await adminLogin(page, '/admin/products')
  await page.reload()
  await expect(page.getByRole('heading', { name: 'Đăng nhập admin' })).toHaveCount(0)
  const other = await (await browser.newContext()).newPage()
  await other.goto('/admin/products')
  await expect(other.getByRole('heading', { name: 'Đăng nhập admin' })).toBeVisible()
  await page.getByRole('button', { name: 'Đăng xuất' }).click()
  await expect(page.getByRole('heading', { name: 'Đăng nhập admin' })).toBeVisible()
})

test('TC-08-56 màn 390 px: không cuộn ngang, bảng cuộn trong khung, form 1 cột', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 800 })
  await adminLogin(page, '/admin/products')
  await expect(page.locator('tbody tr').first()).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true)
  expect(await page.locator('.table-wrap').evaluate((el) => el.scrollWidth > el.clientWidth)).toBe(true)
  await page.getByRole('button', { name: '+ Thêm sản phẩm' }).click()
  const fields = page.getByRole('dialog').locator('.form-grid > .field')
  const lefts = await fields.evaluateAll((els) => els.slice(0, 4).map((e) => Math.round(e.getBoundingClientRect().left)))
  expect(new Set(lefts).size).toBe(1)
})

test('Lịch sử giá và đánh giá mở được từ dòng sản phẩm, có lọc theo kênh', async ({ page }) => {
  await adminLogin(page, '/admin/products')
  await search(page, SKU)
  await row(page, SKU).getByRole('button', { name: 'Lịch sử giá' }).click()
  const history = page.getByRole('dialog')
  await expect(history.getByRole('heading', { name: `Lịch sử giá · ${SKU}` })).toBeVisible()
  await expect(history.locator('tbody tr').first()).toBeVisible() // TC-08-50 vừa đổi giá web
  await expect(history.getByRole('group', { name: 'Lọc theo kênh' })).toBeVisible()
  await history.getByRole('button', { name: 'Đóng' }).first().click()
  await search(page, 'CERA-CLE-01')
  await row(page, 'CERA-CLE-01').getByRole('button', { name: 'Đánh giá' }).click()
  await expect(page.getByRole('dialog').getByRole('heading', { name: 'Đánh giá · CERA-CLE-01' })).toBeVisible()
})

test.afterAll(async ({ request }) => {
  const p = (await adminApi<{ items: { sku: string; id: number; active: boolean }[] }>(request, 'GET', `/api/admin/products?q=${SKU}&size=5`))
    .items.find((x) => x.sku === SKU)
  if (p?.active) await adminApi(request, 'PATCH', `/api/admin/products/${p.id}/active`, { active: false })
})
