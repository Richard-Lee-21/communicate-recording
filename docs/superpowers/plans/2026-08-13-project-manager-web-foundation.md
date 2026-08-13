# Project Manager Web Foundation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Deliver the first usable project-manager Web slice: secure account login, project-level authorization and collaboration, a React project overview, and same-origin production serving from FastAPI.

**Architecture:** FastAPI remains the API and production entry point. Server-side opaque sessions authenticate Web users, project memberships constrain every project query, and immutable audit rows record privileged changes. A React/Vite single-page application consumes `/api` through a typed fetch wrapper; Vite proxies the API in development and FastAPI serves the built SPA in production.

**Tech Stack:** Python 3.11+, FastAPI, SQLAlchemy async, Alembic, Argon2id (`argon2-cffi`), React, TypeScript, Vite, React Router, TanStack Query, Vitest, Testing Library.

## Global Constraints

- There is no public registration endpoint or registration screen.
- Passwords use Argon2id and are never stored, logged, committed, or accepted as a CLI command-line argument in plaintext.
- Browser authentication uses an opaque random session cookie with `HttpOnly`, `SameSite=Lax`, and `Secure` in production; the database stores only the SHA-256 session-token hash.
- Every state-changing cookie-authenticated request must supply `X-CSRF-Token`; the token is an HMAC derived from the raw session token and the configured server secret.
- A project manager may read and operate only projects where they have an active membership. Cross-project access returns `404`, not a resource-enumerating `403`.
- Creating a project creates an `OWNER` membership for the authenticated creator in the same transaction.
- An `OWNER` or system administrator may add or deactivate collaborating project managers. A project must always retain at least one active owner.
- System administrators are lightweight: this batch permits account initialization and project membership correction, but does not add routine approval steps.
- Critical operations write immutable audit events with actor, action, target, project, UTC timestamp, and JSON details.
- API failures use visible `401`, `403`, `404`, `409`, or `422` responses as appropriate; the Web UI must not hide a fresh request failure behind cached data.
- Existing Android source and behavior are out of scope and must remain unchanged.
- All feature behavior is implemented test-first: write a focused failing test, observe the expected failure, implement the minimum behavior, then run focused and regression tests.

## Rollout Boundary

This is plan 1 of the approved project-manager Web design. Follow-up plans will cover: (2) company devices, number pool, stable work seats, and app instances; (3) contacts, CSV import, daily lists, assignment and ordering; (4) business-day locking, normal end-work and manager force-end. This plan must nevertheless produce deployable, testable software by itself.

---

### Task 1: Server Authentication Domain and Secure Session API

**Files:**
- Modify: `server/pyproject.toml`
- Modify: `server/.env.example`
- Modify: `server/app/config.py`
- Modify: `server/app/main.py`
- Modify: `server/app/models/__init__.py`
- Create: `server/app/models/auth.py`
- Create: `server/app/schemas/auth.py`
- Create: `server/app/security.py`
- Create: `server/app/services/auth_service.py`
- Create: `server/app/routes/auth.py`
- Create: `server/app/cli/__init__.py`
- Create: `server/app/cli/create_user.py`
- Create: `server/alembic/versions/0004_add_web_authentication.py`
- Create: `server/tests/test_auth_api.py`
- Create: `server/tests/test_create_user_cli.py`

**Interfaces:**
- Produces enum `UserRole(str, enum.Enum)` with `SYSTEM_ADMIN` and `PROJECT_MANAGER`.
- Produces models `User` and `WebSession`; `User.username_normalized` is globally unique, `User.is_active` defaults true, and `WebSession.token_hash` is globally unique.
- Produces `hash_password(password: str) -> str`, `verify_password(password: str, password_hash: str) -> bool`, `hash_session_token(token: str) -> str`, and `build_csrf_token(session_token: str, secret: str) -> str` in `app.security`.
- Produces dependencies `get_authenticated_session`, `get_current_user`, `require_csrf`, and `require_roles(*roles)` in `app.routes.auth` (or a focused `app.auth_dependencies` module if needed to avoid route coupling).
- Produces `POST /api/auth/login`, `GET /api/auth/me`, and `POST /api/auth/logout`.
- `POST /api/auth/login` accepts `{ "username": string, "password": string }`; success sets cookie `cr_session` and returns `{ "user": { "id", "username", "role" }, "csrf_token": string }`.
- `GET /api/auth/me` returns the same body shape with a freshly derived CSRF token for the current session.
- `POST /api/auth/logout` requires CSRF, revokes the current session, deletes the cookie, and returns `204`.
- The CLI is invoked as `CR_INITIAL_PASSWORD='<secret>' python -m app.cli.create_user --username manager.test --role PROJECT_MANAGER`; it reads only `CR_INITIAL_PASSWORD` and never prints it.

- [ ] **Step 1: Write failing model, password, login, session, CSRF, logout, deactivated-user, and CLI tests**

Add tests that assert:

```python
assert verify_password("correct horse battery staple", hash_password("correct horse battery staple"))
assert not verify_password("wrong", password_hash)
assert password_hash.startswith("$argon2id$")

response = await client.post("/api/auth/login", json={"username": " Manager.Test ", "password": password})
assert response.status_code == 200
assert response.cookies["cr_session"]
assert response.json()["user"]["username"] == "manager.test"
assert response.json()["csrf_token"]

assert (await anonymous_client.get("/api/auth/me")).status_code == 401
assert (await client.post("/api/auth/logout")).status_code == 403
assert (await client.post("/api/auth/logout", headers={"X-CSRF-Token": csrf})).status_code == 204
assert (await client.get("/api/auth/me")).status_code == 401
```

The CLI tests must invoke `main(["--username", "manager.test", "--role", "PROJECT_MANAGER"])` with `CR_INITIAL_PASSWORD` monkeypatched, assert one active user is stored, assert a duplicate normalized username exits nonzero, and assert captured output contains neither the password nor password hash.

- [ ] **Step 2: Run focused tests and verify RED**

Run: `cd server && python -m pytest tests/test_auth_api.py tests/test_create_user_cli.py -q`

Expected: collection/import failure because `app.models.auth`, `app.security`, and auth routes do not exist.

- [ ] **Step 3: Add configuration and authentication tables**

Add these settings with development-safe defaults and production validation:

```python
ENVIRONMENT: Literal["development", "test", "production"] = "development"
SESSION_SECRET: str = "development-only-change-me"
SESSION_TTL_SECONDS: int = 43200
SESSION_COOKIE_NAME: str = "cr_session"

@model_validator(mode="after")
def validate_production_secrets(self) -> "Settings":
    if self.ENVIRONMENT == "production" and self.SESSION_SECRET == "development-only-change-me":
        raise ValueError("SESSION_SECRET must be changed in production")
    return self

@property
def session_cookie_secure(self) -> bool:
    return self.ENVIRONMENT == "production"
```

The migration creates `users` and `web_sessions`, indexes `users.username_normalized`, `web_sessions.token_hash`, `web_sessions.user_id`, and `web_sessions.expires_at`, and uses the existing UUID/date conventions.

- [ ] **Step 4: Implement Argon2id, opaque sessions, CSRF, routes, and secure CLI**

Use `argon2.PasswordHasher()` for password hashes, `secrets.token_urlsafe(48)` for session tokens, `hashlib.sha256` for stored token hashes, and:

```python
def build_csrf_token(session_token: str, secret: str) -> str:
    return hmac.new(secret.encode("utf-8"), session_token.encode("utf-8"), hashlib.sha256).hexdigest()
```

Compare hashes/tokens with constant-time comparison. Login responses must be identical for unknown username, wrong password, and inactive user: `401 {"detail": "Invalid username or password"}`. Set `httponly=True`, `samesite="lax"`, `secure=settings.session_cookie_secure`, `path="/"`, and `max_age=settings.SESSION_TTL_SECONDS`.

- [ ] **Step 5: Run focused and full server tests**

Run: `cd server && python -m pytest tests/test_auth_api.py tests/test_create_user_cli.py -q`

Expected: PASS.

Run: `cd server && python -m pytest -q`

Expected: all pre-existing and new server tests PASS.

- [ ] **Step 6: Verify the migration and commit**

Run with a temporary database URL: `cd server && $env:DATABASE_URL='sqlite+aiosqlite:///./auth-plan-test.db'; python -m alembic upgrade head; python -m alembic check; python -m alembic downgrade 0003; Remove-Item -LiteralPath .\auth-plan-test.db`

Expected: upgrade/downgrade succeed and `alembic check` reports no new upgrade operations.

Commit: `feat(server): add secure web authentication`

---

### Task 2: Project Membership Authorization, Collaboration, and Audit

**Files:**
- Modify: `server/app/models/__init__.py`
- Modify: `server/app/models/project.py`
- Create: `server/app/models/project_membership.py`
- Create: `server/app/models/audit_event.py`
- Modify: `server/app/schemas/project.py`
- Modify: `server/app/routes/projects.py`
- Modify: `server/app/services/project_service.py`
- Create: `server/app/services/audit_service.py`
- Create: `server/alembic/versions/0005_add_project_membership_and_audit.py`
- Rewrite: `server/tests/test_projects_api.py`
- Create: `server/tests/test_project_authorization.py`

**Interfaces:**
- Consumes `User`, `UserRole`, and `get_current_user` from Task 1.
- Produces enum `ProjectMembershipRole` with `OWNER` and `MANAGER`.
- Produces `ProjectMembership(project_id, user_id, role, is_active, created_at, deactivated_at)` with one row per project/user pair.
- Produces immutable `AuditEvent(id, project_id, actor_user_id, action, target_type, target_id, occurred_at, details_json)`.
- Changes `create_project(db, name, actor)` to create project, owner membership, and `PROJECT_CREATED` audit event in one transaction.
- Changes `get_projects(db, actor)` and `get_project_by_id(db, project_id, actor)` to authorize at query time; system admins can see all projects.
- Produces `GET /api/projects/{project_id}/members`, `POST /api/projects/{project_id}/members`, and `DELETE /api/projects/{project_id}/members/{user_id}`.
- Add-member accepts `{ "username": string }`, activates an existing `PROJECT_MANAGER` account as `MANAGER`, returns `201`, and returns `409` if already active.
- Deactivate-member returns `204`; a manager cannot remove an owner, and the final owner cannot be removed.

- [ ] **Step 1: Write failing authorization and membership tests**

Test the matrix with real database rows and login cookies:

```python
assert (await anonymous.get("/api/projects")).status_code == 401
created = await owner.post("/api/projects", json={"name": "Alpha"}, headers=csrf_headers(owner_csrf))
assert created.status_code == 201
assert len((await owner.get("/api/projects")).json()) == 1
assert (await outsider.get(f"/api/projects/{project_id}")).status_code == 404
assert (await outsider.post(f"/api/projects/{project_id}/end", headers=csrf_headers(outsider_csrf))).status_code == 404
assert (await owner.post(f"/api/projects/{project_id}/members", json={"username": "collaborator"}, headers=csrf_headers(owner_csrf))).status_code == 201
assert (await collaborator.get(f"/api/projects/{project_id}")).status_code == 200
assert (await collaborator.delete(f"/api/projects/{project_id}/members/{owner_id}", headers=csrf_headers(collaborator_csrf))).status_code == 403
```

Also assert CSRF failures, duplicate membership `409`, unknown/inactive/non-manager candidate `422`, non-owner add/remove `403`, cross-project member endpoint `404`, owner creation in the same transaction, and audit rows for create/add/remove/end.

- [ ] **Step 2: Run focused tests and verify RED**

Run: `cd server && python -m pytest tests/test_projects_api.py tests/test_project_authorization.py -q`

Expected: FAIL because project endpoints do not authenticate and membership models do not exist.

- [ ] **Step 3: Add membership/audit models and migration**

Use a unique constraint on `(project_id, user_id)`, indexes on active memberships, and `ondelete="RESTRICT"` for audit actor/project references. Store audit details as SQLAlchemy `JSON`, never update or delete audit events through an API.

- [ ] **Step 4: Enforce authorization inside SQL queries and service transactions**

Project lookup for a manager must join active membership in the same statement. Do not fetch a project first and authorize afterward. Return `None` for missing and unauthorized project so routes consistently emit `404`. State-changing routes require CSRF before service execution.

Create/add/remove/end operations commit the business row and audit event together. Preserve the existing idempotent project lifecycle end behavior, but restrict it to an owner or system administrator.

- [ ] **Step 5: Run focused, full server, and migration tests**

Run: `cd server && python -m pytest tests/test_projects_api.py tests/test_project_authorization.py -q`

Expected: PASS.

Run: `cd server && python -m pytest -q`

Expected: all server tests PASS.

Run the same temporary-database Alembic upgrade/check/downgrade procedure, downgrading from `head` to `0004`.

- [ ] **Step 6: Commit**

Commit: `feat(server): enforce project membership permissions`

---

### Task 3: React Web Shell, Authentication, and Error-Safe API Client

**Files:**
- Create: `web/package.json`
- Create: `web/package-lock.json`
- Create: `web/tsconfig.json`
- Create: `web/tsconfig.app.json`
- Create: `web/vite.config.ts`
- Create: `web/index.html`
- Create: `web/src/main.tsx`
- Create: `web/src/app/App.tsx`
- Create: `web/src/app/queryClient.ts`
- Create: `web/src/api/client.ts`
- Create: `web/src/api/types.ts`
- Create: `web/src/auth/AuthProvider.tsx`
- Create: `web/src/auth/LoginPage.tsx`
- Create: `web/src/auth/ProtectedRoute.tsx`
- Create: `web/src/layout/AppShell.tsx`
- Create: `web/src/styles/tokens.css`
- Create: `web/src/styles/global.css`
- Create: `web/src/test/setup.ts`
- Create: `web/src/api/client.test.ts`
- Create: `web/src/auth/LoginPage.test.tsx`
- Create: `web/src/auth/ProtectedRoute.test.tsx`

**Interfaces:**
- Consumes Task 1 endpoints and response types.
- Produces `apiRequest<T>(path: string, options?: ApiRequestOptions): Promise<T>` using `credentials: "include"`.
- `ApiRequestOptions` extends `RequestInit` with `csrf?: boolean`; state-changing callers set `csrf: true`, which reads the current token from the auth store and sends `X-CSRF-Token`.
- Produces `ApiError` with numeric `status` and string `detail`.
- Produces routes `/login` and authenticated `/projects`.
- The initial design is a desktop-first internal operations UI with Chinese copy, clear status colors, keyboard-visible focus, and a responsive single-column fallback.

- [ ] **Step 1: Scaffold package metadata and write failing Web tests**

Use scripts:

```json
{
  "dev": "vite",
  "build": "tsc -b && vite build",
  "test": "vitest run",
  "test:watch": "vitest"
}
```

Configure Vite to proxy `/api` and `/health` to `http://127.0.0.1:8000`. Tests assert credentials are included, CSRF is added only when requested, JSON errors become visible `ApiError`s, login redirects to `/projects`, invalid login displays `用户名或密码错误`, and protected routes redirect anonymous users to `/login`.

- [ ] **Step 2: Run Web tests and verify RED**

Run: `cd web && npm install && npm test`

Expected: FAIL because components/client implementations do not exist.

- [ ] **Step 3: Implement API client, auth provider, login, protected shell, and styles**

The login screen contains username/password labels, a single `登录` submit button, no registration link, disabled submission while pending, inline field validation, and a persistent error alert on failure. On app bootstrap call `/api/auth/me`; show a neutral loading screen until resolved. Do not render cached authenticated content after a `401`; clear auth state and redirect to login.

The shell header displays `沟通录音管理`, the current username/role, and `退出登录`. Logout sends CSRF and returns to `/login`.

- [ ] **Step 4: Run Web tests, typecheck, and production build**

Run: `cd web && npm test`

Expected: all Web tests PASS.

Run: `cd web && npm run build`

Expected: TypeScript succeeds and `web/dist/index.html` is generated.

- [ ] **Step 5: Commit**

Commit: `feat(web): add secure login application shell`

---

### Task 4: Project Overview and Collaboration UI

**Files:**
- Create: `web/src/projects/projectApi.ts`
- Create: `web/src/projects/ProjectOverviewPage.tsx`
- Create: `web/src/projects/CreateProjectDialog.tsx`
- Create: `web/src/projects/ProjectWorkspacePage.tsx`
- Create: `web/src/projects/ProjectMembersPanel.tsx`
- Modify: `web/src/app/App.tsx`
- Modify: `web/src/layout/AppShell.tsx`
- Create: `web/src/projects/ProjectOverviewPage.test.tsx`
- Create: `web/src/projects/ProjectMembersPanel.test.tsx`

**Interfaces:**
- Consumes authenticated project and member APIs from Task 2.
- Produces `useProjects`, `useProject`, `useProjectMembers`, `useCreateProject`, `useAddProjectMember`, and `useRemoveProjectMember` TanStack Query hooks.
- Produces routes `/projects` and `/projects/:projectId`.
- Project workspace contains disabled/future navigation labels for the approved areas (`今日进度`, `今日名单`, `联系人`, `工作席位`, `项目成员`, `审计日志`) but this batch activates only `项目成员`; unimplemented areas must be visually labeled `后续批次`, not appear functional.

- [ ] **Step 1: Write failing overview, create, access-error, and membership UI tests**

Assert that the page renders active projects, a zero-state, and a `创建项目` dialog; trims the project name; disables duplicate submits; invalidates the list on success; retains a visible API error while cached project cards exist; routes card clicks to the workspace; allows owners to add/remove collaborators; and hides those controls for managers while still showing the member list.

- [ ] **Step 2: Run focused tests and verify RED**

Run: `cd web && npm test -- src/projects/ProjectOverviewPage.test.tsx src/projects/ProjectMembersPanel.test.tsx`

Expected: FAIL because project components and hooks do not exist.

- [ ] **Step 3: Implement the project overview and member management**

Project cards show project name, lifecycle state, creation time in `Asia/Shanghai`, and an explicit `进入项目` action. The create dialog requires 1–255 non-whitespace characters. Member mutations require CSRF and display `401/403/404/409/422` detail text in an ARIA alert. All mutation buttons stay disabled while their own request is pending.

Do not invent progress metrics before the later daily-work APIs exist; use `今日进度将在名单批次接入` as honest empty content.

- [ ] **Step 4: Run focused and full Web verification**

Run: `cd web && npm test`

Expected: all Web tests PASS.

Run: `cd web && npm run build`

Expected: production build PASS.

- [ ] **Step 5: Commit**

Commit: `feat(web): add project overview and collaborators`

---

### Task 5: FastAPI Production SPA Serving and End-to-End Smoke Verification

**Files:**
- Modify: `server/app/config.py`
- Modify: `server/app/main.py`
- Modify: `server/.env.example`
- Create: `server/app/web.py`
- Create: `server/tests/test_web_serving.py`
- Modify: `server/README.md`
- Create: `web/README.md`

**Interfaces:**
- Consumes `web/dist` from Task 3/4.
- Produces `install_web_routes(app: FastAPI, dist_dir: Path) -> None`.
- Serves hashed files under `/assets`, `index.html` for non-API client routes, and never converts unknown `/api/*` paths into HTML.
- Adds setting `WEB_DIST_DIR: str = "../web/dist"` relative to the server working directory.

- [ ] **Step 1: Write failing static and SPA fallback tests**

Using a temporary directory containing `index.html` and `assets/app.js`, assert:

```python
assert (await client.get("/")).headers["content-type"].startswith("text/html")
assert (await client.get("/projects")).text == index_html
assert (await client.get("/projects/some-id")).text == index_html
assert (await client.get("/assets/app.js")).text == javascript
assert (await client.get("/api/not-a-real-route")).status_code == 404
assert "text/html" not in (await client.get("/api/not-a-real-route")).headers.get("content-type", "")
```

Also test that API-only development startup remains valid when the dist directory does not exist.

- [ ] **Step 2: Run focused test and verify RED**

Run: `cd server && python -m pytest tests/test_web_serving.py -q`

Expected: FAIL because `install_web_routes` does not exist.

- [ ] **Step 3: Implement safe static serving and document local commands**

Register API routers before the SPA catch-all. Add immutable cache headers for `/assets/*` and `no-cache` for `index.html`. The README runbook must include:

```powershell
cd server
python -m pip install -e ".[dev]"
python -m alembic upgrade head
$env:CR_INITIAL_PASSWORD='<enter locally>'
python -m app.cli.create_user --username manager.test --role PROJECT_MANAGER
python -m uvicorn app.main:app --reload

cd web
npm install
npm run dev
```

And production build:

```powershell
cd web
npm ci
npm run build
cd ..\server
python -m uvicorn app.main:app --host 0.0.0.0 --port 8000
```

- [ ] **Step 4: Run complete verification**

Run: `cd server && python -m pytest -q`

Expected: all server tests PASS.

Run: `cd web && npm test && npm run build`

Expected: all Web tests and production build PASS.

Run: `cd server && $env:DATABASE_URL='sqlite+aiosqlite:///./foundation-final-test.db'; python -m alembic upgrade head; python -m alembic check; python -m alembic downgrade base; Remove-Item -LiteralPath .\foundation-final-test.db`

Expected: full migration chain upgrades and downgrades cleanly and check reports no pending operations.

- [ ] **Step 5: Commit**

Commit: `feat: serve project manager web from fastapi`

---

## Completion Gate

- The first test account can be initialized without exposing a password.
- Anonymous and cross-project requests are rejected by automated tests.
- A project manager can log in, create a project, see only their projects, enter a project, and manage collaborators when they are the owner.
- The browser can run through Vite during development and through FastAPI after `npm run build`.
- Server tests, Web tests, TypeScript build, Alembic upgrade/check/downgrade, and existing Android-source non-modification checks pass.
- A final whole-branch review reports both specification compliance and code quality approval before merge.
