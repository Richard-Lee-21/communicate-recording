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

## Deployment boundary

Upload-session writes currently use a process-local `asyncio.Lock`. This is
supported only for one server process on one node. Running multiple Uvicorn
workers or multiple nodes requires a shared/distributed lock and must not be
treated as supported by the current implementation.

Authentication, device ownership checks, production PostgreSQL validation,
object storage, HTTPS, monitoring, backup, and restore procedures are not yet
implemented or verified. The current server is a development implementation,
not a production deployment.
