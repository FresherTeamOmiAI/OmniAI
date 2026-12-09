import { afterEach, describe, expect, it, vi } from 'vitest'
import { adminHeaders, basicToken, loadToken, saveToken, staffSession } from './auth'

afterEach(() => {
  sessionStorage.clear()
  vi.unstubAllGlobals()
})

describe('basicToken', () => {
  it('mã hoá user:pass thành header Basic', () => {
    expect(basicToken('admin', 'admin')).toBe('Basic YWRtaW46YWRtaW4=')
  })

  it('mật khẩu có dấu tiếng Việt được mã hoá UTF-8 (btoa thường sẽ lỗi)', () => {
    const token = basicToken('quản trị', 'mật khẩu')
    const decoded = new TextDecoder().decode(Uint8Array.from(atob(token.slice('Basic '.length)), (c) => c.charCodeAt(0)))
    expect(decoded).toBe('quản trị:mật khẩu')
  })
})

describe('phiên nhân viên (T-58.6)', () => {
  it('phiên cookie không gửi Authorization; chuỗi Basic của script vẫn gửi', () => {
    expect(adminHeaders('staff-session:lan:AGENT')).toEqual({ 'X-Requested-With': 'XMLHttpRequest' })
    expect(adminHeaders('Basic abc')).toEqual({ 'X-Requested-With': 'XMLHttpRequest', Authorization: 'Basic abc' })
    expect(staffSession('staff-session:lan:AGENT')).toEqual({ username: 'lan', role: 'AGENT' })
    expect(staffSession('Basic abc')).toBeNull()
  })

  it('bản cũ lưu chuỗi Basic (mật khẩu base64) trong sessionStorage: đọc thì xoá', () => {
    sessionStorage.setItem('omniai.admin.basic', 'Basic YWRtaW46YWRtaW4=')
    expect(loadToken()).toBeNull()
    expect(sessionStorage.getItem('omniai.admin.basic')).toBeNull()
  })
})

describe('loadToken / saveToken', () => {
  it('lưu rồi đọc lại trong sessionStorage, null thì xoá và gọi đăng xuất ở backend', () => {
    const fetchMock = vi.fn().mockResolvedValue(new Response(null, { status: 204 }))
    vi.stubGlobal('fetch', fetchMock)
    expect(loadToken()).toBeNull()
    saveToken('staff-session:admin:ADMIN')
    expect(loadToken()).toBe('staff-session:admin:ADMIN')
    saveToken(null)
    expect(loadToken()).toBeNull()
  })

  it('trình duyệt chặn storage thì không ném lỗi', () => {
    vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => {
      throw new Error('blocked')
    })
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new Error('blocked')
    })

    expect(() => saveToken('staff-session:admin:ADMIN')).not.toThrow()
    expect(loadToken()).toBeNull()
  })
})
