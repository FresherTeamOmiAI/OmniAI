import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '../../shared/lib/http'
import { startStaffSession } from './auth'
import { LoginForm } from './LoginForm'

vi.mock('./auth', () => ({ startStaffSession: vi.fn() }))

afterEach(() => {
  cleanup()
})

function fillAndSubmit(username: string, password: string) {
  fireEvent.change(screen.getByLabelText('Tên đăng nhập'), { target: { value: username } })
  fireEvent.change(screen.getByLabelText('Mật khẩu'), { target: { value: password } })
  fireEvent.click(screen.getByRole('button', { name: 'Đăng nhập' }))
}

describe('LoginForm (cổng đăng nhập admin)', () => {
  it('đúng tài khoản: mở phiên nhân viên (cookie HttpOnly, T-58.6) rồi báo onLogin', async () => {
    vi.mocked(startStaffSession).mockResolvedValue('staff-session:admin:ADMIN')
    const onLogin = vi.fn()
    render(<LoginForm notice={null} onLogin={onLogin} />)

    fillAndSubmit('admin', 'admin')

    await waitFor(() => expect(onLogin).toHaveBeenCalledWith('staff-session:admin:ADMIN'))
    expect(startStaffSession).toHaveBeenCalledWith('admin', 'admin')
  })

  it('sai tài khoản (401): hiện lỗi dễ hiểu, không gọi onLogin', async () => {
    vi.mocked(startStaffSession).mockRejectedValue(new ApiError(401, null, 'Unauthorized'))
    const onLogin = vi.fn()
    render(<LoginForm notice={null} onLogin={onLogin} />)

    fillAndSubmit('admin', 'sai')

    expect(await screen.findByRole('alert')).toHaveProperty('textContent', 'Sai tài khoản hoặc mật khẩu.')
    expect(onLogin).not.toHaveBeenCalled()
  })

  it('lỗi khác (vd. backend tắt): hiện đúng thông báo lỗi', async () => {
    vi.mocked(startStaffSession).mockRejectedValue(new ApiError(502, null, 'Lỗi tải dữ liệu (HTTP 502)'))
    render(<LoginForm notice={null} onLogin={vi.fn()} />)

    fillAndSubmit('admin', 'admin')

    expect(await screen.findByRole('alert')).toHaveProperty('textContent', 'Lỗi tải dữ liệu (HTTP 502)')
  })

  it('hiện thông báo phiên hết hạn khi có notice', () => {
    render(<LoginForm notice="Phiên đăng nhập đã hết hạn" onLogin={vi.fn()} />)

    expect(screen.getByRole('status').textContent).toBe('Phiên đăng nhập đã hết hạn')
  })
})
