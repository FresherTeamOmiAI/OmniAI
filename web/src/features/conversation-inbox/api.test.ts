import { afterEach, describe, expect, it, vi } from 'vitest'
import { listConversations } from './api'
import type { InboxFilter } from './types'

const base: InboxFilter = {
  channel: '', from: '', to: '', hasViolation: false, handoff: false, customerId: null, queue: false, page: 0,
}

function lastUrl(fetchMock: ReturnType<typeof vi.fn>): URL {
  return new URL(String(fetchMock.mock.calls.at(-1)?.[0]), 'http://localhost')
}

describe('listConversations', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('lọc theo khách ở mọi kênh (T-59.1)', async () => {
    const fetchMock = vi.fn().mockImplementation(() => Promise.resolve(new Response(
      JSON.stringify({ items: [], total: 0, page: 0, size: 20 }),
      { status: 200, headers: { 'content-type': 'application/json' } })))
    vi.stubGlobal('fetch', fetchMock)

    await listConversations('t', { ...base, customerId: 42 })
    expect(lastUrl(fetchMock).searchParams.get('customerId')).toBe('42')

    await listConversations('t', base)
    expect(lastUrl(fetchMock).searchParams.has('customerId')).toBe(false)
  })
})
