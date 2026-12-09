import { readFileSync } from 'node:fs'
import { expect, test } from '@playwright/test'
import { adminApi, adminLogin, chat, eventually, openChat } from './support'

// US-42 mục B: độ trễ & chi phí (docs/testcases/US-42.md). Cần backend + ai-brain ghi log ra file:
// BACKEND_LOG (mặc định ../logs/backend.log), BRAIN_LOG (mặc định ../logs/brain.log).
const BACKEND_LOG = process.env.BACKEND_LOG ?? '../logs/backend.log'
const BRAIN_LOG = process.env.BRAIN_LOG ?? '../logs/brain.log'

const read = (path: string) => readFileSync(path, 'utf8')
const today = () => new Date().toLocaleDateString('en-CA', { timeZone: 'Asia/Ho_Chi_Minh' })

interface Report { overall: { llmReplies: number; replies: number } }

test('TC-42-01, 03 log backend và ai-brain cùng số token; câu ngoài phạm vi có độ trễ, không có token', async ({ page, request }) => {
  const backendMark = read(BACKEND_LOG).length
  const metrics = () => adminApi<Report>(request, 'GET', `/api/admin/metrics?from=${today()}&to=${today()}&channel=WEB`)

  await page.goto('/')
  await openChat(page)
  await chat(page, 'Kem chống nắng nào hợp da dầu vậy shop?')
  const line = await eventually(async () => {
    const m = /Trả lời WEB:(\S+) sau (\d+) ms \(provider=(\w+), model=([^,]+), token vào=(\d+), ra=(\d+)\)/.exec(read(BACKEND_LOG).slice(backendMark))
    return m
  }, 15_000, 'dòng log "Trả lời WEB"')
  const [, messageId, , provider, , tokensIn, tokensOut] = line
  expect(provider).not.toBe('null')
  expect(Number(tokensIn)).toBeGreaterThan(0)
  const brain = new RegExp(`chat ${messageId} .*tokens_in=(\\d+) tokens_out=(\\d+)`).exec(read(BRAIN_LOG))
  expect(brain, `log ai-brain có dòng chat ${messageId}`).toBeTruthy()
  expect([brain![1], brain![2]]).toEqual([tokensIn, tokensOut])

  // TC-42-03: câu bị luật phạm vi chặn ở ai-brain: có câu trả lời (độ trễ) nhưng số câu gọi LLM không tăng.
  const before = await metrics()
  const mark = read(BACKEND_LOG).length
  await chat(page, '1 + 1 bằng mấy')
  const scoped = await eventually(async () => /Trả lời WEB:\S+ sau \d+ ms \(provider=([^,]+), model=([^,]+), token vào=([^,]+), ra=([^)]+)\)/
    .exec(read(BACKEND_LOG).slice(mark)), 15_000, 'dòng log câu ngoài phạm vi')
  expect(scoped[3]).toMatch(/^(null|0)$/)
  const after = await eventually(async () => {
    const r = await metrics()
    return r.overall.replies > before.overall.replies ? r : null
  }, 10_000, 'số câu trả lời tăng')
  expect(after.overall.llmReplies).toBe(before.overall.llmReplies)
})

test('TC-42-02, 04, 05, 07, 08 màn /admin/metrics', async ({ page }) => {
  await adminLogin(page, '/admin/metrics')
  await expect(page.getByRole('heading', { name: 'Độ trễ & chi phí của bot' })).toBeVisible()

  // TC-42-02: 4 ô số có giá trị, đường p95 có điểm, có vạch mục tiêu 5 s.
  const stats = page.locator('.stat-row .stat-value')
  await expect(stats).toHaveCount(4)
  for (const value of await stats.allTextContents()) expect(value.trim()).not.toBe('')
  await expect(page.locator('.viz-target')).toHaveCount(1)
  await expect(page.locator('.viz-series.viz-web .viz-dot').first()).toBeAttached()

  // TC-42-08 (1280 px): 4 ô trên 1 hàng, 2 biểu đồ thanh cạnh nhau, không kéo ngang.
  const tops = await stats.evaluateAll((els) => els.map((e) => Math.round(e.getBoundingClientRect().top)))
  expect(new Set(tops).size).toBe(1)
  const bars = page.locator('.metrics-grid > .metrics-panel')
  const [a, b] = await bars.evaluateAll((els) => els.map((e) => e.getBoundingClientRect().top))
  expect(Math.abs(a - b)).toBeLessThan(2)
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true)

  // TC-42-07: rê chuột trên biểu đồ đường → đường dọc + tooltip ngày và p95 từng kênh.
  const plot = page.locator('.viz-plot svg rect').last()
  await plot.scrollIntoViewIfNeeded()
  const box = (await plot.boundingBox())!
  await plot.hover({ position: { x: box.width - 5, y: box.height / 2 } })
  await expect(page.locator('.viz-crosshair')).toBeAttached() // đường dọc rộng 0 px: Playwright coi là ẩn
  await expect(page.locator('.viz-tooltip')).toContainText(/Web: /)

  // TC-42-04: chip Shopee.
  await page.getByRole('group', { name: 'Kênh' }).getByRole('button', { name: 'Shopee', exact: true }).click()
  await expect(page).toHaveURL(/channel=SHOPEE/)
  const rows = page.locator('.product-table tbody tr td:first-child')
  await expect.poll(async () => [...new Set(await rows.allTextContents())]).toEqual(['Shopee'])

  // TC-42-05: khoảng không có dữ liệu.
  await page.getByLabel('Từ').fill('2020-01-01')
  await page.getByLabel('Đến').fill('2020-01-02')
  await expect(page.getByText('Chưa có câu trả lời nào của bot trong khoảng này')).toBeVisible()
})

test('TC-42-06 bảng theo kênh: p95 từng kênh và chi phí / hội thoại free tier', async ({ page, request }) => {
  await adminLogin(page, '/admin/metrics')
  const report = await adminApi<{ freeTier: boolean; byChannel: { channel: string; summary: { p95Ms: number | null } }[] }>(
    request, 'GET', `/api/admin/metrics?from=${today()}&to=${today()}`)
  const body = page.locator('.product-table tbody')
  for (const c of report.byChannel) {
    const label = { WEB: 'Web', SHOPEE: 'Shopee', TIKTOK: 'TikTok Shop' }[c.channel]!
    await expect(body.locator('tr', { has: page.locator('td', { hasText: new RegExp(`^${label}$`) }) })).toBeVisible()
  }
  if (report.freeTier) await expect(body.locator('tr').last()).toContainText(/0đ \(≈ .+\)/)
})
