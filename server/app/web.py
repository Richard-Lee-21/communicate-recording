"""Safe serving for a built single-page web application."""

from __future__ import annotations

from pathlib import Path

from fastapi import FastAPI, HTTPException, Request
from fastapi.responses import FileResponse
from fastapi.staticfiles import StaticFiles


class ImmutableStaticFiles(StaticFiles):
    """Serve fingerprinted web assets with a long-lived cache policy."""

    async def get_response(self, path: str, scope: dict) -> FileResponse:
        response = await super().get_response(path, scope)
        if response.status_code == 200:
            response.headers["Cache-Control"] = "public, max-age=31536000, immutable"
        return response


def install_web_routes(app: FastAPI, dist_dir: Path) -> None:
    """Install static asset and client-route handlers when a web build exists."""
    index_file = dist_dir / "index.html"
    if not index_file.is_file():
        return

    assets_dir = dist_dir / "assets"
    if assets_dir.is_dir():
        app.mount("/assets", ImmutableStaticFiles(directory=assets_dir), name="web-assets")

    @app.get("/{path:path}", include_in_schema=False)
    async def web_app(path: str, request: Request) -> FileResponse:
        if request.url.path == "/api" or request.url.path.startswith("/api/"):
            raise HTTPException(status_code=404, detail="Not Found")
        return FileResponse(index_file, headers={"Cache-Control": "no-cache"})
