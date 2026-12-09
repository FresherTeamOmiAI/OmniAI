import { expect, test } from '@playwright/test'
import { RUN, adminLogin } from './support'

// T-58.6: tài khoản nhân viên. ADMIN tạo AGENT ở /admin/staff; AGENT đăng nhập chỉ thấy Hội thoại, vào màn khác bị chặn;
// khoá thì AGENT bị đăng xuất. Màn admin dùng cookie HttpOnly, không còn chuỗi Basic trong sessionStorage.
test('ADMIN tạo AGENT, AGENT chỉ vào Hội thoại, khoá thì mất phiên', async ({ page, browser }) => {
  const agent = `ui.agent.${RUN}`
  await adminLogin(page, '/admin/staff')
  await expect(page.getByRole('heading', { name: 'Nhân viên' })).toBeVisible()
  const storage = await page.evaluate(() => JSON.stringify(sessionStorage))
  expect(storage).not.toContain('Basic ')
  const cookie = (await page.context().cookies()).find((c) => c.name === 'omniai_staff')
  expect(cookie?.httpOnly).toBe(true)

  await page.getByLabel('Tên đăng nhập').fill(agent)
  await page.getByLabel('Mật khẩu').fill('mat-khau-agent')
  await page.getByLabel('Vai trò').selectOption('AGENT')
  await page.getByRole('button', { name: 'Thêm nhân viên' }).click()
  await expect(page.getByRole('status')).toHaveText(`Đã tạo ${agent} (AGENT).`)

  const other = await (await browser.newContext()).newPage()
  await other.goto('/admin/conversations')
  await other.getByLabel('Tên đăng nhập').fill(agent)
  await other.getByLabel('Mật khẩu').fill('mat-khau-agent')
  await other.getByRole('button', { name: 'Đăng nhập' }).click()
  await expect(other.getByRole('heading', { name: 'Hội thoại' })).toBeVisible()
  await other.reload()
  const nav = other.getByRole('navigation', { name: 'Quản trị' })
  await expect(nav.getByRole('link', { name: 'Admin · Hội thoại' })).toBeVisible()
  await expect(nav.getByRole('link', { name: 'Admin · Sản phẩm' })).toHaveCount(0)
  await other.goto('/admin/products')
  await expect(other.getByRole('alert')).toContainText('không có quyền')

  const row = page.locator('tbody tr', { hasText: agent })
  await row.getByRole('button', { name: 'Khoá' }).click()
  await expect(page.getByRole('status')).toHaveText(`Đã khoá ${agent}.`)
  await other.goto('/admin/conversations')
  await expect(other.getByRole('heading', { name: 'Đăng nhập admin' })).toBeVisible({ timeout: 40_000 })
})
