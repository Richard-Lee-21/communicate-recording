import { afterEach, describe, expect, it, vi } from 'vitest'
import { ApiClient, ApiError } from './client'

describe('ApiClient', () => {
  afterEach(() => vi.unstubAllGlobals())

  it('includes browser credentials on every API request', async () => {
    const fetchMock = vi.fn().mockImplementation(() => Promise.resolve(new Response(JSON.stringify({ ok: true }))))
    vi.stubGlobal('fetch', fetchMock)

    await new ApiClient().request<{ ok: boolean }>('/api/example')

    expect(fetchMock).toHaveBeenCalledWith('/api/example', expect.objectContaining({ credentials: 'include' }))
  })

  it('adds the CSRF header only when requested', async () => {
    const fetchMock = vi.fn().mockImplementation(() => Promise.resolve(new Response(JSON.stringify({ ok: true }))))
    vi.stubGlobal('fetch', fetchMock)
    const client = new ApiClient()
    client.setCsrfToken('csrf-value')

    await client.request('/api/read')
    await client.request('/api/write', { csrf: true, method: 'POST' })

    expect((fetchMock.mock.calls[0][1].headers as Headers).get('X-CSRF-Token')).toBeNull()
    expect((fetchMock.mock.calls[1][1].headers as Headers).get('X-CSRF-Token')).toBe('csrf-value')
  })

  it('returns undefined for a 204 response', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(null, { status: 204 })))
    await expect(new ApiClient().request('/api/auth/logout')).resolves.toBeUndefined()
  })

  it('turns JSON API failures into visible ApiError details', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(JSON.stringify({ detail: '用户名或密码错误' }), { status: 401 })))
    await expect(new ApiClient().request('/api/auth/login')).rejects.toMatchObject({ status: 401, detail: '用户名或密码错误' } satisfies Partial<ApiError>)
  })

  it('falls back for non-JSON and non-string API error details', async () => {
    const client = new ApiClient()
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(new Response('bad gateway', { status: 502, statusText: 'Bad Gateway' })))
    await expect(client.request('/api/bad')).rejects.toMatchObject({ status: 502, detail: 'Bad Gateway' })
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(new Response(JSON.stringify({ detail: { code: 'bad' } }), { status: 422, statusText: 'Unprocessable Content' })))
    await expect(client.request('/api/invalid')).rejects.toMatchObject({ status: 422, detail: 'Unprocessable Content' })
  })

  it('does not leak CSRF tokens or 401 handlers across client lifetimes', async () => {
    const first = new ApiClient()
    const second = new ApiClient()
    const firstHandler = vi.fn()
    const secondHandler = vi.fn()
    first.setCsrfToken('first-token')
    first.setUnauthorizedHandler(firstHandler)
    second.setUnauthorizedHandler(secondHandler)
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(new Response(JSON.stringify({ detail: 'unauthorized' }), { status: 401 })).mockResolvedValueOnce(new Response(JSON.stringify({ ok: true }))))

    await expect(first.request('/api/first')).rejects.toBeInstanceOf(ApiError)
    await second.request('/api/second', { csrf: true, method: 'POST' })

    expect(firstHandler).toHaveBeenCalledTimes(1)
    expect(secondHandler).not.toHaveBeenCalled()
    expect((vi.mocked(fetch).mock.calls[1]![1]!.headers as Headers).get('X-CSRF-Token')).toBeNull()
  })
})
