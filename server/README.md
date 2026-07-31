# Communicate Recording Server

## Local setup

```powershell
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -e ".[dev,pg]"
.\.venv\Scripts\python.exe -m pytest -q
.\.venv\Scripts\python.exe -m alembic upgrade head
.\.venv\Scripts\python.exe -m alembic current
.\.venv\Scripts\python.exe -m alembic check
.\.venv\Scripts\python.exe -m uvicorn app.main:app --reload
```

The default database is local SQLite for development. The application enables
SQLite foreign-key enforcement on every connection. Copy `.env.example` to
`.env` and replace `DATABASE_URL` with a `postgresql+asyncpg://` URL when
validating a production database.

`GET /health` returns HTTP 200 only when the configured database accepts a
simple query. Database failures return a non-sensitive HTTP 503 response.

## Daily communication workflow

The current vertical slice uses an explicit project-manager list and explicit
teacher start/end operations:

```text
POST /api/projects/{project_id}/daily-lists
GET  /api/devices/{device_id}/daily-lists/{business_date}
POST /api/daily-lists/{list_id}/items/{item_id}/rounds
POST /api/communication-rounds/{round_id}/end
GET  /api/devices/{device_id}/daily-lists/{business_date}
```

The create request supplies `teacher_id`, `business_date`, `created_by`, and an
ordered `contact_ids` array. Item state is derived from rounds. A completed item
remains selectable: starting it again creates another round without duplicating
or reordering the item. `communicated_contact_count` counts distinct contacts;
`completed_round_count` counts completed rounds.

The server never creates follow-up work or a next-day list. Those lists remain
project-manager-authored. The device read endpoint resolves the teacher and
project through the device's active `TeacherBinding`.

These endpoints currently do not enforce authenticated project-manager or
device principals. They are development-only and must not be exposed to an
untrusted network until role, project-scope, and device-credential checks are
implemented.

## Deployment boundary

Upload-session writes currently use a process-local `asyncio.Lock`. This is
supported only for one server process on one node. Running multiple Uvicorn
workers or multiple nodes requires a shared/distributed lock and must not be
treated as supported by the current implementation.

The daily-list management surface is currently API/Swagger only; the Web
project-manager UI and one-time binding-code flow are not implemented.
Authentication, device ownership checks, production PostgreSQL validation,
object storage, HTTPS, monitoring, backup, and restore procedures are not yet
implemented or verified. The current server is a development implementation,
not a production deployment.
