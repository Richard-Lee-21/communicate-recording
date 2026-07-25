# Communicate Recording Server

## Local setup

```powershell
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -e ".[dev,pg]"
.\.venv\Scripts\python.exe -m pytest -v
.\.venv\Scripts\python.exe -m uvicorn app.main:app --reload
```

The default database is local SQLite. Copy `.env.example` to `.env` and replace
`DATABASE_URL` with a `postgresql+asyncpg://` URL when PostgreSQL is available.

`GET /health` returns HTTP 200 only when the configured database accepts a
simple query. Database failures return a non-sensitive HTTP 503 response.
