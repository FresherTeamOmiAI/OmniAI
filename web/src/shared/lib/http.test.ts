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

    await expect(postJson('/api/orders', { sku: 'A' })).resolves.toEqual({ ok: true })

    const [path, init] = fetchMock.mock.calls[0]
    expect(path).toBe('/api/orders')
    expect(init.method).toBe('POST')
    expect(init.headers).toEqual({ 'Content-Type': 'application/json' })
    expect(init.body).toBe('{"sku":"A"}')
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
