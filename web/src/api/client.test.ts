import { afterEach, describe, expect, it, vi } from 'vitest'
import { ApiError, apiRequest, setCsrfToken } from './client'

describe('apiRequest', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
    setCsrfToken(null)
  })

  it('includes browser credentials on every API request', async () => {
    const fetchMock = vi.fn().mockImplementation(() => Promise.resolve(new Response(JSON.stringify({ ok: true }))))
    vi.stubGlobal('fetch', fetchMock)

    await apiRequest<{ ok: boolean }>('/api/example')

    expect(fetchMock).toHaveBeenCalledWith('/api/example', expect.objectContaining({ credentials: 'include' }))
  })

  it('adds the CSRF header only when requested', async () => {
    const fetchMock = vi.fn().mockImplementation(() => Promise.resolve(new Response(JSON.stringify({ ok: true }))))
    vi.stubGlobal('fetch', fetchMock)
    setCsrfToken('csrf-value')

    await apiRequest('/api/read')
    await apiRequest('/api/write', { csrf: true, method: 'POST' })

    expect((fetchMock.mock.calls[0][1].headers as Headers).get('X-CSRF-Token')).toBeNull()
    expect((fetchMock.mock.calls[1][1].headers as Headers).get('X-CSRF-Token')).toBe('csrf-value')
  })

  it('turns JSON API failures into visible ApiError details', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(new Response(JSON.stringify({ detail: '用户名或密码错误' }), { status: 401 })),
    )

    await expect(apiRequest('/api/auth/login')).rejects.toMatchObject({ status: 401, detail: '用户名或密码错误' } satisfies Partial<ApiError>)
  })
})
