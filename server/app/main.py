"""FastAPI application factory."""

from __future__ import annotations

from pathlib import Path

from fastapi import FastAPI

from app.config import get_settings
from app.routes.daily_communications import router as daily_communications_router
from app.routes.auth import router as auth_router
from app.routes.health import router as health_router
from app.routes.projects import router as projects_router
from app.routes.uploads import router as uploads_router
from app.web import install_web_routes


def create_app() -> FastAPI:
    """Build and return the FastAPI application instance."""
    settings = get_settings()
    app = FastAPI(title="Communicate Recording API", version="0.1.0")
    app.include_router(health_router)
    app.include_router(auth_router)
    app.include_router(projects_router)
    if settings.legacy_unauthenticated_device_api_enabled:
        app.include_router(daily_communications_router)
        app.include_router(uploads_router)
    install_web_routes(app, Path(settings.WEB_DIST_DIR))
    return app




app = create_app()
