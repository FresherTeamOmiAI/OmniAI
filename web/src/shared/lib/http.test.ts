import { afterEach, describe, expect, it, vi } from 'vitest'
import { ApiError, getJson, postJson, requestJson, wsUrl } from './http'

function stubFetch(response: Response) {
  const fetchMock = vi.fn().mockResolvedValue(response)
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('requestJson', () => {
  it('trả JSON khi thành công và gửi body dạng JSON', async () => {
    const fetchMock = stubFetch(Response.json({ ok: true }))

    await expect(postJson('/api/auth/otp', { sku: 'A' })).resolves.toEqual({ ok: true })

    const [path, init] = fetchMock.mock.calls[0]
    expect(path).toBe('/api/auth/otp')
    expect(init.method).toBe('POST')
    expect(init.credentials).toBe('same-origin')
    expect(init.headers).toEqual({ 'Content-Type': 'application/json' })
    expect(init.body).toBe('{"sku":"A"}')
  })

  // T-58.5: phiên khách là cookie HttpOnly nên request ghi tới /api/me, /api/orders phải gửi lại cookie XSRF-TOKEN.
  it('request ghi tới API của khách gửi X-XSRF-TOKEN lấy từ cookie', async () => {
    document.cookie = 'XSRF-TOKEN=abc%3D1'
    const fetchMock = stubFetch(Response.json({ id: 1 }))

    await postJson('/api/orders', { items: [] })

    const [path, init] = fetchMock.mock.calls[0]
    expect(path).toBe('/api/orders')
    expect(init.headers).toEqual({ 'Content-Type': 'application/json', 'X-XSRF-TOKEN': 'abc=1' })
    document.cookie = 'XSRF-TOKEN=; expires=Thu, 01 Jan 1970 00:00:00 GMT'
  })

  it('chưa có cookie XSRF-TOKEN thì GET /api/me 1 lần để backend cấp rồi mới gửi', async () => {
    const fetchMock = vi.fn()
      .mockImplementationOnce(async () => {
        document.cookie = 'XSRF-TOKEN=moi'
        return Response.json({ id: 1 })
      })
      .mockResolvedValue(new Response(null, { status: 204 }))
    vi.stubGlobal('fetch', fetchMock)

    await requestJson('/api/me/logout', { method: 'POST' })

    expect(fetchMock.mock.calls[0][0]).toBe('/api/me')
    expect(fetchMock.mock.calls[1][0]).toBe('/api/me/logout')
    expect(fetchMock.mock.calls[1][1].headers).toEqual({ 'X-XSRF-TOKEN': 'moi' })
    document.cookie = 'XSRF-TOKEN=; expires=Thu, 01 Jan 1970 00:00:00 GMT'
  })

  it('Bearer (client API) và request đọc không cần CSRF', async () => {
    const fetchMock = vi.fn().mockImplementation(async () => Response.json({}))
    vi.stubGlobal('fetch', fetchMock)
    await requestJson('/api/me/link-codes', { method: 'POST', headers: { Authorization: 'Bearer x' } })
    await getJson('/api/me')
    expect(fetchMock).toHaveBeenCalledTimes(2)
    expect(fetchMock.mock.calls[0][1].headers).toEqual({ Authorization: 'Bearer x' })
  })

  it('GET không gửi body và không đặt Content-Type', async () => {
    const fetchMock = stubFetch(Response.json([1, 2]))

    await expect(getJson('/api/products')).resolves.toEqual([1, 2])
    expect(fetchMock.mock.calls[0][1]).toMatchObject({ method: 'GET', body: undefined, headers: {} })
  })

  it('204 No Content trả undefined, không đọc body', async () => {
    stubFetch(new Response(null, { status: 204 }))

    await expect(requestJson('/api/me/link-requests/1', { method: 'DELETE' })).resolves.toBeUndefined()
  })

  it('lỗi có ProblemDetail: message lấy từ detail, giữ status và problem', async () => {
    stubFetch(
      new Response(JSON.stringify({ title: 'Bad Request', detail: 'SKU đã tồn tại', status: 400 }), {
        status: 400,
        headers: { 'Content-Type': 'application/problem+json' },
      }),
    )

    const error = await postJson('/api/admin/products', {}).catch((e: unknown) => e)
    expect(error).toBeInstanceOf(ApiError)
    expect((error as ApiError).status).toBe(400)
    expect((error as ApiError).message).toBe('SKU đã tồn tại')
    expect((error as ApiError).problem?.title).toBe('Bad Request')
  })

  it('lỗi không phải JSON: dùng câu mặc định theo GET / POST', async () => {
    stubFetch(new Response('Bad gateway', { status: 502, headers: { 'Content-Type': 'text/html' } }))
    await expect(getJson('/api/products')).rejects.toThrow('Lỗi tải dữ liệu (HTTP 502)')

    stubFetch(new Response('Bad gateway', { status: 502, headers: { 'Content-Type': 'text/html' } }))
    await expect(postJson('/api/orders', {})).rejects.toThrow('Lỗi gửi dữ liệu (HTTP 502)')
  })

  it('JSON lỗi hỏng thì vẫn ném ApiError với câu mặc định', async () => {
    stubFetch(new Response('{not json', { status: 500, headers: { 'Content-Type': 'application/json' } }))

    const error = await getJson('/api/products').catch((e: unknown) => e)
    expect(error).toBeInstanceOf(ApiError)
    expect((error as ApiError).problem).toBeNull()
  })
})

describe('wsUrl', () => {
  it('http -> ws, giữ host của trang', () => {
    expect(wsUrl('/ws/chat')).toBe(`ws://${location.host}/ws/chat`)
  })
})
