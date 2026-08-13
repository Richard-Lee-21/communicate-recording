export interface AuthUser {
  id: string
  username: string
  role: string
}

export interface AuthResponse {
  user: AuthUser
  csrf_token: string
}
