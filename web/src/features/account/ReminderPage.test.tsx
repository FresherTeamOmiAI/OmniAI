import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { dismissReminder, fetchReminders, setReminderConsent } from './api'
import { ReminderPanel } from './ReminderPage'
import type { Reminders } from './types'

vi.mock('./api', () => ({ fetchReminders: vi.fn(), setReminderConsent: vi.fn(), dismissReminder: vi.fn() }))

afterEach(() => {
  cleanup()
  vi.clearAllMocks()
})

const DUE: Reminders = {
  enabled: true,
  enabledAt: '2026-12-01T00:00:00Z',
  items: [
    { id: 7, kind: 'REPURCHASE', productId: 3, sku: 'CERA-CLE-01', productName: 'Sữa rửa mặt CeraVe',
      eventOn: '2026-12-10', dueOn: '2026-12-03', channel: 'SHOPEE', orderId: 11 },
    { id: 8, kind: 'EXPIRY', productId: 4, sku: 'MASK-01', productName: 'Mặt nạ đất sét',
      eventOn: '2026-12-15', dueOn: '2026-12-01', channel: 'WEB', orderId: 12 },
  ],
}

const renderPanel = () => render(<MemoryRouter><ReminderPanel token="t" /></MemoryRouter>)

describe('ReminderPanel (nhắc mua lại, US-39)', () => {
  it('chưa bật: không có danh sách, tick đồng ý thì bật và hiện nhắc', async () => {
    vi.mocked(fetchReminders).mockResolvedValue({ enabled: false, enabledAt: null, items: [] })
    vi.mocked(setReminderConsent).mockResolvedValue(DUE)
    renderPanel()

    expect(await screen.findByRole('heading', { name: 'Chưa bật nhắc' })).toBeTruthy()
    expect(screen.queryByRole('heading', { name: 'Đến hạn' })).toBeNull()

    fireEvent.click(screen.getByRole('checkbox'))

    await waitFor(() => expect(setReminderConsent).toHaveBeenCalledWith('t', true))
    expect(await screen.findByText('Sữa rửa mặt CeraVe')).toBeTruthy()
    expect(screen.getByText(/mua trên Shopee/)).toBeTruthy()
    expect(screen.getByText(/Hết hạn sau mở/)).toBeTruthy()
  })

  it('bỏ qua 1 nhắc: gọi API rồi ẩn đúng nhắc đó', async () => {
    vi.mocked(fetchReminders).mockResolvedValue(DUE)
    vi.mocked(dismissReminder).mockResolvedValue(undefined)
    renderPanel()

    fireEvent.click(await screen.findByRole('button', { name: 'Bỏ qua nhắc Sữa rửa mặt CeraVe' }))

    await waitFor(() => expect(screen.queryByText('Sữa rửa mặt CeraVe')).toBeNull())
    expect(dismissReminder).toHaveBeenCalledWith('t', 7)
    expect(screen.getByText('Mặt nạ đất sét')).toBeTruthy()
  })

  it('tắt nhắc: gửi enabled=false, danh sách biến mất', async () => {
    vi.mocked(fetchReminders).mockResolvedValue(DUE)
    vi.mocked(setReminderConsent).mockResolvedValue({ enabled: false, enabledAt: null, items: [] })
    renderPanel()

    fireEvent.click(await screen.findByRole('checkbox'))

    expect(await screen.findByRole('heading', { name: 'Chưa bật nhắc' })).toBeTruthy()
    expect(setReminderConsent).toHaveBeenCalledWith('t', false)
    expect(screen.queryByText('Sữa rửa mặt CeraVe')).toBeNull()
  })
})
