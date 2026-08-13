"""Environment gate for unauthenticated legacy device APIs."""

from __future__ import annotations

import secrets

import pytest
from httpx import ASGITransport, AsyncClient
from pydantic import ValidationError

from app.config import Settings, get_settings
from app.main import create_app


@pytest.mark.asyncio
@pytest.mark.parametrize("environment", ["development", "test"])
async def test_legacy_device_routes_remain_registered_outside_production(
    monkeypatch: pytest.MonkeyPatch,
    environment: str,
) -> None:
    monkeypatch.setenv("ENVIRONMENT", environment)
    monkeypatch.delenv("ENABLE_LEGACY_UNAUTHENTICATED_DEVICE_API", raising=False)
    get_settings.cache_clear()
    try:
        app = create_app()
        async with AsyncClient(transport=ASGITransport(app=app), base_url="http://test") as client:
            upload = await client.get("/api/uploads/not-a-uuid")
            daily_list = await client.get("/api/daily-lists/not-a-uuid")
    finally:
        get_settings.cache_clear()

    assert upload.status_code == 422
    assert daily_list.status_code == 422


@pytest.mark.asyncio
async def test_production_excludes_all_legacy_device_routes(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("ENVIRONMENT", "production")
    monkeypatch.setenv("SESSION_SECRET", secrets.token_urlsafe(32))
    monkeypatch.delenv("ENABLE_LEGACY_UNAUTHENTICATED_DEVICE_API", raising=False)
    get_settings.cache_clear()
    try:
        app = create_app()
        async with AsyncClient(transport=ASGITransport(app=app), base_url="http://test") as client:
            responses = [
                await client.get("/api/uploads/not-a-uuid"),
                await client.get("/api/daily-lists/not-a-uuid"),
            ]
    finally:
        get_settings.cache_clear()

    for response in responses:
        assert response.status_code == 404
        assert response.json() == {"detail": "Not Found"}
        assert "text/html" not in response.headers.get("content-type", "")


def test_production_rejects_explicit_legacy_device_api_enablement() -> None:
    with pytest.raises(ValidationError, match="legacy unauthenticated device API"):
        Settings(
            ENVIRONMENT="production",
            SESSION_SECRET=secrets.token_urlsafe(32),
            ENABLE_LEGACY_UNAUTHENTICATED_DEVICE_API=True,
        )
