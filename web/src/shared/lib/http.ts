// Gọi API backend. Dev: /api được Vite proxy sang http://localhost:8080.
import type { ProblemDetail } from '../types'

/** Lỗi HTTP. `problem` có khi backend trả ProblemDetail (application/problem+json). */
export class ApiError extends Error {
  readonly status: number
  readonly problem: ProblemDetail | null

  constructor(status: number, problem: ProblemDetail | null, fallback: string) {
    super(problem?.detail ?? problem?.title ?? fallback)
    this.name = 'ApiError'
    this.status = status
    this.problem = problem
  }
}

export interface RequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE'
  body?: unknown
  headers?: Record<string, string>
}

// Phiên khách nằm trong cookie HttpOnly (T-58.5): request ghi tới API của khách phải gửi lại cookie XSRF-TOKEN ở header.
const CUSTOMER_API = /^\/api\/(me|orders)(\/|$|\?)/
const SAFE = new Set(['GET', 'HEAD', 'OPTIONS'])

function readCookie(name: string): string | null {
  const match = document.cookie.split('; ').find((c) => c.startsWith(`${name}=`))
  return match ? decodeURIComponent(match.slice(name.length + 1)) : null
}

/** Header CSRF cho request ghi bằng cookie phiên. Chưa có cookie XSRF-TOKEN thì GET /api/me 1 lần để backend cấp. */
async function csrfHeader(path: string, method: string, headers: Record<string, string>): Promise<Record<string, string>> {
  if (SAFE.has(method) || !CUSTOMER_API.test(path) || 'Authorization' in headers) return {}
  let token = readCookie('XSRF-TOKEN')
  if (!token) {
    await fetch('/api/me', { credentials: 'same-origin' }).catch(() => undefined)
    token = readCookie('XSRF-TOKEN')
  }
  return token ? { 'X-XSRF-TOKEN': token } : {}
}

export async function requestJson<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const { method = 'GET', body, headers: given = {} } = options
  const headers = { ...given, ...(await csrfHeader(path, method, given)) }
  const res = await fetch(path, {
    method,
    credentials: 'same-origin',
    headers: body === undefined ? headers : { 'Content-Type': 'application/json', ...headers },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  if (!res.ok) {
    const problem = await readProblem(res)
    const fallback = method === 'GET' ? `Lỗi tải dữ liệu (HTTP ${res.status})` : `Lỗi gửi dữ liệu (HTTP ${res.status})`
    throw new ApiError(res.status, problem, fallback)
  }
  // 204 No Content (vd. từ chối liên kết) không có body để đọc.
  if (res.status === 204) return undefined as T
  return res.json()
}

export function getJson<T>(path: string): Promise<T> {
  return requestJson(path)
}

export function postJson<T>(path: string, body: unknown): Promise<T> {
  return requestJson(path, { method: 'POST', body })
}

async function readProblem(res: Response): Promise<ProblemDetail | null> {
  if (!(res.headers.get('Content-Type') ?? '').includes('json')) return null
  try {
    return (await res.json()) as ProblemDetail
  } catch {
    return null
  }
}

export function wsUrl(path: string): string {
  const protocol = location.protocol === 'https:' ? 'wss' : 'ws'
  return `${protocol}://${location.host}${path}`
}
