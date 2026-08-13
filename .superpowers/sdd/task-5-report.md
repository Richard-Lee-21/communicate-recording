# Task 5 Report: FastAPI Production SPA Serving

## Implementation

- Added `WEB_DIST_DIR=../web/dist`, resolved from the server working directory.
- Added conditional SPA serving: no built distribution means API-only startup.
- Registered all API routers before the SPA fallback; `/api/*` remains JSON 404.
- Serves `/assets/*` with `public, max-age=31536000, immutable` and `index.html`
  with `no-cache`.
- Added ASGI integration coverage for root, nested client routes, assets, API 404,
  and absent-build startup; also smoke-tested the actual Vite build with ASGI.
- Documented the exact PowerShell development and production workflows. Initial
  user setup reads `CR_INITIAL_PASSWORD` only from the local process environment.

## TDD record

- RED: `python -m pytest tests/test_web_serving.py -q` failed during collection
  with `ModuleNotFoundError: No module named 'app.web'`.
- GREEN: after the minimal implementation, the focused test command passed with
  `2 passed`.

## Verification

- `cd server && python -m pytest -q`: 55 passed.
- `cd web && npm test`: 8 test files and 36 tests passed.
- `cd web && npm run build`: passed (`tsc -b && vite build`).
- Alembic SQLite upgrade to head, `alembic check`, downgrade to base, and test
  database cleanup: passed; check reported `No new upgrade operations detected.`
- ASGI actual-built-dist smoke: `/`, `/projects`, and `/projects/some-id` each
  returned HTML with `no-cache`; the hashed JS asset returned with immutable
  cache; unknown API URLs returned JSON 404.
- `git diff --check`: passed.

## Self-review

Specification and code-quality review found no blocking issues. The serving
implementation uses FastAPI's `StaticFiles` and `FileResponse`, only mounts
existing build content, and preserves API route precedence.

## Concern

The built `web/dist` directory is intentionally gitignored. Production serving
therefore requires the documented `npm run build` step before starting FastAPI;
without it the server intentionally remains API-only.
