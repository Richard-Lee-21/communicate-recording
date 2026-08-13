export interface ApiRequestOptions extends RequestInit {
  csrf?: boolean
}

export class ApiError extends Error {
  constructor(readonly status: number, readonly detail: string) {
    super(detail)
    this.name = 'ApiError'
  }
}

export class ApiClient {
  private csrfToken: string | null = null
  private unauthorizedHandler: ((detail: string, path: string) => void) | null = null

  setCsrfToken(token: string | null) {
    this.csrfToken = token
  }

  setUnauthorizedHandler(handler: ((detail: string, path: string) => void) | null) {
    this.unauthorizedHandler = handler
  }

  async request<T>(path: string, options: ApiRequestOptions = {}): Promise<T> {
    const { csrf, headers: suppliedHeaders, ...requestOptions } = options
    const headers = new Headers(suppliedHeaders)
    if (csrf && this.csrfToken) headers.set('X-CSRF-Token', this.csrfToken)

    const response = await fetch(path, { ...requestOptions, credentials: 'include', headers })
    if (!response.ok) {
      let detail = response.statusText || '请求失败'
      try {
        const body: unknown = await response.json()
        if (typeof body === 'object' && body !== null && 'detail' in body && typeof body.detail === 'string') detail = body.detail
      } catch {
        // Preserve the HTTP status text when the error response is not JSON.
      }
      const error = new ApiError(response.status, detail)
      if (error.status === 401) this.unauthorizedHandler?.(error.detail, path)
      throw error
    }
    if (response.status === 204) return undefined as T
    return response.json() as Promise<T>
  }
}
