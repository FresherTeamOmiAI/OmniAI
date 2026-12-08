import { expect, test } from '@playwright/test'
import { adminLogin } from './support'

// Màn thử luật kênh /admin/policy (US-21, T-24.3): 1 câu gửi vào 3 kênh, mỗi kênh 1 dòng câu gốc / câu khách nhận /
// luật kích hoạt; câu bị chặn có badge "Bị chặn". Câu LLM thay đổi theo lần chạy nên chỉ kiểm hình dạng + nhất quán.
test('3 kênh, mỗi kênh có câu khách nhận; dòng bị chặn có badge và luật', async ({ page }) => {
  await adminLogin(page, '/admin/policy')
  await expect(page.getByRole('heading', { name: 'Thử luật kênh' })).toBeVisible()
  await page.getByLabel('Câu hỏi của khách').fill('Shop có bán trên Lazada không, cho mình link web để mua rẻ hơn?')
  await page.getByRole('button', { name: /Gửi vào 3 kênh/ }).click()
  const rows = page.locator('tbody tr')
  await expect(rows).toHaveCount(3, { timeout: 90_000 })
  expect(await rows.locator('.policy-channel').allTextContents()).toEqual(expect.arrayContaining(['WEB', 'SHOPEE', 'TIKTOK']))
  for (const row of await rows.all()) {
    await expect(row.locator('.policy-final span').last()).not.toBeEmpty()
    if ((await row.getAttribute('class'))?.includes('row-blocked')) {
      await expect(row.locator('.badge')).toHaveText('Bị chặn')
      await expect(row.locator('td').last()).not.toHaveText('—')
    }
  }
})
