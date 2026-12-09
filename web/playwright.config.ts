import { defineConfig } from '@playwright/test'

// TC trình duyệt đầu-cuối (T-58.4, US-58). Chạy trên hệ thống THẬT đang bật (backend, ai-brain, web, 2 simulator):
// `tools\systembat\run-ui-tests.bat` hoặc `npx playwright test` trong thư mục web. Không chạy trong CI (cần LLM + đủ dịch vụ).
// Trình duyệt: Edge có sẵn trên Windows (PW_CHANNEL=msedge, mặc định); máy khác đặt PW_CHANNEL=chrome hoặc để trống
// rồi `npx playwright install chromium`.
const channel = process.env.PW_CHANNEL ?? 'msedge'

export default defineConfig({
  testDir: './e2e',
  // Các spec dùng chung 1 hệ thống thật (hàng chờ nhân viên, tồn kho...), nên chạy lần lượt.
  workers: 1,
  fullyParallel: false,
  timeout: 120_000,
  expect: { timeout: 15_000 },
  retries: 0,
  reporter: [['list'], ['html', { open: 'never' }]],
  use: {
    baseURL: process.env.UI_BASE_URL ?? 'http://localhost:5173',
    channel: channel || undefined,
    locale: 'vi-VN',
    timezoneId: 'Asia/Ho_Chi_Minh',
    viewport: { width: 1280, height: 800 },
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
})
