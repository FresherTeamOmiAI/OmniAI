import { afterEach, describe, expect, it, vi } from 'vitest'
import { basicToken, loadToken, saveToken } from './auth'

afterEach(() => {
  sessionStorage.clear()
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

describe('loadToken / saveToken', () => {
  it('lưu rồi đọc lại trong sessionStorage, null thì xoá', () => {
    expect(loadToken()).toBeNull()
    saveToken('Basic abc')
    expect(loadToken()).toBe('Basic abc')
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

    expect(() => saveToken('Basic abc')).not.toThrow()
    expect(loadToken()).toBeNull()
  })
})
