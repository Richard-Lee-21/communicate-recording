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

## Review fixes

### Scope completed

- Replaced the module-global CSRF token and unauthorized callback with an instance-owned `ApiClient`. Each `AuthProvider` owns exactly one client instance, exposes it through `AuthContext`, and clears it on unmount.
- Gated the entire application router, including `/login`, during `/api/auth/me` bootstrap. Authenticated `/login` visits now redirect to `/projects`; bootstrap failure has an accessible Chinese error and retry action instead of being treated as anonymous.
- Versioned bootstrap/login requests so older `/me` work cannot write over a newer login session.
- Logout starts its CSRF-protected request before local sensitive state/query cache are immediately cleared. It catches failed server logout and displays a persistent accessible Chinese message after redirecting to login.
- Added exact coverage for blank forms (no login request), pending duplicate submits, API 204, non-JSON errors, non-string `detail` fallback, bootstrap retry/network errors, stale bootstrap resolution, client-lifetime isolation, and logout failure UI.

### RED evidence

After adding the review regression tests before production refactoring, the command below exited `1`:

```powershell
cd web
npm test
```

It reported 11 failing tests across four files. Expected failures included `TypeError: ApiClient is not a constructor`, absent `无法验证登录状态` retry UI, absent `正在验证登录状态…` login gate, `/login` not redirecting an authenticated session, and authentication content remaining after a provider-client `401`. This established the review behavior was not present before the implementation.

### GREEN evidence

Focused lifecycle regression command:

```powershell
cd web
npm test -- src/auth/AuthProvider.test.tsx
```

Result: 1 test file passed, 3 tests passed, exit `0`.

Final commands:

```powershell
cd web
npm test
npm run build
```

Results: `npm test` passed 4 test files / 18 tests with exit `0`. `npm run build` passed `tsc -b && vite build` with exit `0`, producing `web/dist/index.html` and hashed assets.

### Re-review fixes

The provider still owns an instance-scoped `ApiClient`, but now exposes the promised exact consumer contract through `AuthContext`:

```ts
apiRequest<T>(path: string, options?: ApiRequestOptions): Promise<T>
```

The login caller explicitly passes `csrf: true`; since no session token exists before login, the client intentionally omits `X-CSRF-Token` while still recording the state-changing opt-in. Provider teardown now increments the request generation before clearing token/handler, so a pending bootstrap or login resolution cannot repopulate an unmounted provider client.

#### RED

After adding the new contract and teardown tests first, the focused command exited `1`:

```powershell
cd web
npm test -- src/auth/AuthProvider.test.tsx src/auth/LoginPage.test.tsx
```

The expected failures were `TypeError: apiRequest is not a function` in both public-interface and unmount-with-pending-bootstrap tests, proving that consumers could not call the required context API before the fix.

#### GREEN

Focused tests then passed: 2 files / 12 tests, exit `0`. Final verification commands were:

```powershell
cd web
npm test
npm run build
```

Final results: `npm test` passed 4 files / 20 tests, exit `0`; `npm run build` (`tsc -b && vite build`) passed, exit `0`, and generated `web/dist/index.html`.
