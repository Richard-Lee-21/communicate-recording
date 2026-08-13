"""Integration tests for serving the built project-manager SPA."""

from __future__ import annotations

from pathlib import Path

import pytest
from httpx import ASGITransport, AsyncClient

from app.main import create_app


@pytest.fixture
def built_web(tmp_path: Path) -> tuple[Path, str, str]:
    """Create a minimal Vite-like build output."""
    index_html = "<!doctype html><html><body><div id=\"root\"></div></body></html>"
    javascript = "console.log('project manager')"
    (tmp_path / "assets").mkdir()
    (tmp_path / "index.html").write_text(index_html, encoding="utf-8")
    (tmp_path / "assets" / "app.js").write_text(javascript, encoding="utf-8")
    return tmp_path, index_html, javascript


@pytest.mark.asyncio
async def test_create_app_serves_built_web_without_catching_api(
    monkeypatch: pytest.MonkeyPatch,
    built_web: tuple[Path, str, str],
) -> None:
    dist_dir, index_html, javascript = built_web
    monkeypatch.setenv("WEB_DIST_DIR", str(dist_dir))

    from app.config import get_settings

    get_settings.cache_clear()
    app = create_app()

    try:
        async with AsyncClient(transport=ASGITransport(app=app), base_url="http://test") as client:
            root = await client.get("/")
            project = await client.get("/projects")
            project_detail = await client.get("/projects/some-id")
            asset = await client.get("/assets/app.js")
            unknown_api = await client.get("/api/not-a-real-route")
            root_head = await client.head("/")
            project_head = await client.head("/projects/some-id")
            asset_head = await client.head("/assets/app.js")
    finally:
        get_settings.cache_clear()

    assert root.headers["content-type"].startswith("text/html")
    assert root.headers["cache-control"] == "no-cache"
    assert project.text == index_html
    assert project_detail.text == index_html
    assert asset.text == javascript
    assert asset.headers["cache-control"] == "public, max-age=31536000, immutable"
    assert unknown_api.status_code == 404
    assert "text/html" not in unknown_api.headers.get("content-type", "")
    assert root_head.status_code == 200
    assert root_head.headers["cache-control"] == "no-cache"
    assert root_head.headers["content-type"].startswith("text/html")
    assert root_head.content == b""
    assert project_head.status_code == 200
    assert project_head.headers["cache-control"] == "no-cache"
    assert project_head.headers["content-type"].startswith("text/html")
    assert project_head.content == b""
    assert asset_head.status_code == 200
    assert asset_head.headers["cache-control"] == "public, max-age=31536000, immutable"
    assert asset_head.content == b""


@pytest.mark.asyncio
async def test_create_app_reserves_assets_when_the_build_has_no_assets_directory(
    monkeypatch: pytest.MonkeyPatch, tmp_path: Path
) -> None:
    (tmp_path / "index.html").write_text("<html>SPA</html>", encoding="utf-8")
    monkeypatch.setenv("WEB_DIST_DIR", str(tmp_path))

    from app.config import get_settings

    get_settings.cache_clear()
    app = create_app()
    try:
        async with AsyncClient(transport=ASGITransport(app=app), base_url="http://test") as client:
            responses = {
                "asset-root-get": await client.get("/assets"),
                "asset-root-head": await client.head("/assets"),
                "asset-slash-get": await client.get("/assets/"),
                "asset-slash-head": await client.head("/assets/"),
                "asset-file-get": await client.get("/assets/not-built.js"),
                "asset-file-head": await client.head("/assets/not-built.js"),
            }
    finally:
        get_settings.cache_clear()

    for name, response in responses.items():
        assert response.status_code == 404, name
        assert "text/html" not in response.headers.get("content-type", ""), name


@pytest.mark.asyncio
async def test_create_app_returns_json_404_for_unknown_api_methods(
    monkeypatch: pytest.MonkeyPatch, built_web: tuple[Path, str, str]
) -> None:
    dist_dir, _, _ = built_web
    monkeypatch.setenv("WEB_DIST_DIR", str(dist_dir))

    from app.config import get_settings

    get_settings.cache_clear()
    app = create_app()
    try:
        async with AsyncClient(transport=ASGITransport(app=app), base_url="http://test") as client:
            responses = {
                method: await client.request(method, "/api/not-a-real-route")
                for method in ("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "TRACE")
            }
    finally:
        get_settings.cache_clear()

    for method, response in responses.items():
        assert response.status_code == 404, method
        assert "text/html" not in response.headers.get("content-type", ""), method
        if method != "HEAD":
            assert response.json() == {"detail": "Not Found"}


@pytest.mark.asyncio
async def test_api_fallback_preserves_a_known_endpoint_method_error(
    monkeypatch: pytest.MonkeyPatch, built_web: tuple[Path, str, str]
) -> None:
    dist_dir, _, _ = built_web
    monkeypatch.setenv("WEB_DIST_DIR", str(dist_dir))

    from app.config import get_settings

    get_settings.cache_clear()
    app = create_app()
    try:
        async with AsyncClient(transport=ASGITransport(app=app), base_url="http://test") as client:
            response = await client.get("/api/auth/login")
            trace_response = await client.request("TRACE", "/api/auth/login")
    finally:
        get_settings.cache_clear()

    assert response.status_code == 405
    assert response.headers["allow"] == "POST"
    assert trace_response.status_code == 405
    assert trace_response.headers["allow"] == "POST"


def test_create_app_starts_without_a_built_web_directory(
    monkeypatch: pytest.MonkeyPatch, tmp_path: Path
) -> None:
    missing_dist = tmp_path / "missing-dist"
    monkeypatch.setenv("WEB_DIST_DIR", str(missing_dist))

    from app.config import get_settings

    get_settings.cache_clear()
    try:
        app = create_app()
    finally:
        get_settings.cache_clear()

    assert not any(getattr(route, "path", None) == "/{path:path}" for route in app.routes)
