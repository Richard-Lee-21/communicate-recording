"""Safe serving for a built single-page web application."""

from __future__ import annotations

from pathlib import Path

from fastapi import FastAPI, Request
from fastapi.responses import FileResponse, JSONResponse, Response
from starlette.routing import Match, Route
from fastapi.staticfiles import StaticFiles


class ImmutableStaticFiles(StaticFiles):
    """Serve fingerprinted web assets with a long-lived cache policy."""

    async def get_response(self, path: str, scope: dict) -> FileResponse:
        response = await super().get_response(path, scope)
        if response.status_code == 200:
            response.headers["Cache-Control"] = "public, max-age=31536000, immutable"
        return response


class AnyMethodRoute(Route):
    """A path route that dispatches every HTTP method to its endpoint."""

    def __init__(self, path: str, endpoint: object) -> None:
        super().__init__(path, endpoint, methods=["GET"])
        self.methods = None


def install_web_routes(app: FastAPI, dist_dir: Path) -> None:
    """Install static asset and client-route handlers when a web build exists."""
    index_file = dist_dir / "index.html"
    if not index_file.is_file():
        return

    assets_dir = dist_dir / "assets"
    if assets_dir.is_dir():
        app.mount("/assets", ImmutableStaticFiles(directory=assets_dir), name="web-assets")
    else:
        @app.api_route("/assets", methods=["GET", "HEAD"], include_in_schema=False)
        @app.api_route("/assets/", methods=["GET", "HEAD"], include_in_schema=False)
        @app.api_route(
            "/assets/{path:path}",
            methods=["GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"],
            include_in_schema=False,
        )
        async def missing_web_asset(path: str = "") -> JSONResponse:
            return JSONResponse(status_code=404, content={"detail": "Not Found"})

    async def unknown_api_route(request: Request) -> JSONResponse:
        allowed_methods: set[str] = set()
        routes = [
            child
            for route in app.routes
            for child in getattr(getattr(route, "original_router", None), "routes", [route])
        ]
        for route in routes:
            if getattr(route, "endpoint", None) is unknown_api_route:
                continue
            if not getattr(route, "path", "").startswith("/api"):
                continue
            match, _ = route.matches(request.scope)
            if match is Match.PARTIAL:
                allowed_methods.update(getattr(route, "methods", set()) or set())
        if allowed_methods:
            return JSONResponse(
                status_code=405,
                content={"detail": "Method Not Allowed"},
                headers={"Allow": ", ".join(sorted(allowed_methods))},
            )
        return JSONResponse(status_code=404, content={"detail": "Not Found"})

    app.router.routes.extend(
        [
            AnyMethodRoute("/api", unknown_api_route),
            AnyMethodRoute("/api/{path:path}", unknown_api_route),
        ]
    )

    @app.api_route("/{path:path}", methods=["GET", "HEAD"], include_in_schema=False)
    async def web_app(path: str, request: Request) -> Response:
        if request.method == "HEAD":
            return Response(
                status_code=200,
                headers={"Cache-Control": "no-cache"},
                media_type="text/html",
            )
        return FileResponse(index_file, headers={"Cache-Control": "no-cache"})
