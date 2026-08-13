# Communicate Recording Web

The project-manager web UI is a Vite application.

## Development

```powershell
cd web
npm install
npm run dev
```

Vite serves the UI locally during development. In a separate terminal starting
at the repository root, start the API with the commands in `../server/README.md`.

## Production build

```powershell
cd web
npm ci
npm run build
cd ..\server
python -m uvicorn app.main:app --host 0.0.0.0 --port 8000
```

The build writes `web/dist`. From the `server` directory FastAPI resolves its
default `WEB_DIST_DIR=../web/dist`, serves fingerprinted files at `/assets`,
and returns `index.html` for browser routes such as `/projects`. If `dist` is
absent, FastAPI still starts as an API-only server for backend development.
