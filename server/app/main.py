"""FastAPI application factory."""

from __future__ import annotations

from fastapi import FastAPI

from app.routes.daily_communications import router as daily_communications_router
from app.routes.auth import router as auth_router
from app.routes.health import router as health_router
from app.routes.projects import router as projects_router
from app.routes.uploads import router as uploads_router


def create_app() -> FastAPI:
    """Build and return the FastAPI application instance."""
    app = FastAPI(title="Communicate Recording API", version="0.1.0")
    app.include_router(health_router)
    app.include_router(auth_router)
    app.include_router(projects_router)
    app.include_router(daily_communications_router)
    app.include_router(uploads_router)
    return app




app = create_app()
