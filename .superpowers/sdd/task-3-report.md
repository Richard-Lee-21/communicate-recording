# Task 3 report: React Web Shell, Authentication, and Error-Safe API Client

## Result

Implemented the React, TypeScript, and Vite web shell in `web/`. It provides Chinese login and authenticated project-shell routes, session-cookie requests, opt-in CSRF headers, visible API errors, logout, and clears cached/authenticated content following any API `401`.

## TDD evidence

### RED

Command run from `web/`:

```powershell
npm install; npm test
```

Result: `npm install` completed (`added 168 packages`, `0 vulnerabilities`). `npm test` exited `1`, with all three test suites failing to resolve the intentionally absent modules:

- `src/api/client.ts`
- `src/auth/AuthProvider.tsx`
- `src/auth/LoginPage.tsx`
- `src/auth/ProtectedRoute.tsx`

This was the expected RED state: tests existed first, while their implementation imports did not.

A dedicated `401` cache/session clearing regression test was also added and first run before the global unauthorized callback existed. It failed because authenticated content remained on `/projects`, proving the required behavior was not yet implemented. After adding the handler, the focused command passed:

```powershell
npm test -- src/auth/ProtectedRoute.test.tsx
```

with `2 passed` tests.

### GREEN

Commands run from `web/`:

```powershell
npm test
npm run build
```

Results:

- `npm test`: 3 test files passed, 7 tests passed, exit `0`.
- `npm run build`: `tsc -b && vite build` succeeded, exit `0`.
- Build output includes `web/dist/index.html` and hashed JS/CSS assets.

## Installation

`npm install` completed successfully and generated the committed `web/package-lock.json`. The resolved tooling reports Vite `7.3.6` and Vitest `4.1.10` during final verification.

## Files created

- Project/tooling: `web/package.json`, `web/package-lock.json`, TypeScript configs, `vite.config.ts`, `index.html`
- Application: `web/src/main.tsx`, app/query setup, API client/types, authentication provider/login/protection, application shell, and focused CSS
- Tests: API client, login page, protected-route tests, plus test setup

## Self-review

- Confirmed `apiRequest` always uses `credentials: "include"` and only sends `X-CSRF-Token` when the caller uses `csrf: true`.
- Confirmed JSON API failures are represented as `ApiError(status, detail)` and displayed in the login alert.
- Confirmed bootstrap calls `/api/auth/me`, keeps a neutral loading state until resolution, redirects anonymous sessions, and globally clears React Query cache and auth state on `401`.
- Confirmed logout uses CSRF, clears state even if the request fails, and returns to `/login`.
- Confirmed login contains exactly one submit action and no registration link; blank-field validation and pending disabled state are present.
- Confirmed Vite proxies `/api` and `/health` to the server; CSS has visible keyboard focus and mobile single-column fallback.
- Ran `git diff --check`: no whitespace errors. No server, Android, or project-overview files were modified.

## Concerns

No blocking concerns. `ApiError` surfaces a fallback detail for non-JSON failures; this is intentional so UI errors remain visible. Project list functionality is intentionally a clearly labeled placeholder for Task 4.
