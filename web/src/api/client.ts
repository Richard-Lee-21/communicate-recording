export interface ApiRequestOptions extends RequestInit {
  csrf?: boolean
}

let csrfToken: string | null = null
let unauthorizedHandler: (() => void) | null = null

export function setCsrfToken(token: string | null) {
  csrfToken = token
}

export function setUnauthorizedHandler(handler: (() => void) | null) {
  unauthorizedHandler = handler
}

export class ApiError extends Error {
  readonly status: number
  readonly detail: string

  constructor(status: number, detail: string) {
    super(detail)
    this.name = 'ApiError'
    this.status = status
    this.detail = detail
  }
}

export async function apiRequest<T>(path: string, options: ApiRequestOptions = {}): Promise<T> {
  const { csrf, headers: suppliedHeaders, ...requestOptions } = options
  const headers = new Headers(suppliedHeaders)

  if (csrf && csrfToken) {
    headers.set('X-CSRF-Token', csrfToken)
  }

  const response = await fetch(path, {
    ...requestOptions,
    credentials: 'include',
    headers,
  })

  if (!response.ok) {
    let detail = response.statusText || '请求失败'
    try {
      const body: unknown = await response.json()
      if (typeof body === 'object' && body !== null && 'detail' in body && typeof body.detail === 'string') {
        detail = body.detail
      }
    } catch {
      // A non-JSON error is still surfaced through a meaningful ApiError.
    }
    const error = new ApiError(response.status, detail)
    if (error.status === 401) unauthorizedHandler?.()
    throw error
  }

  if (response.status === 204) {
    return undefined as T
  }
  return response.json() as Promise<T>
}
