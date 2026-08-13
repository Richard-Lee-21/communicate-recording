"""Executable smoke test for the documented production startup contract."""

from __future__ import annotations

from collections.abc import AsyncIterator
from pathlib import Path
import secrets

from httpx import ASGITransport, AsyncClient
from pydantic import ValidationError
import pytest
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.config import Settings, get_settings
from app.database import Base, build_engine, get_db, get_session
from app.main import create_app
from app.models.auth import User, UserRole
from app.security import hash_password


def production_runbook_block() -> str:
    readme = (Path(__file__).parents[1] / "README.md").read_text(encoding="utf-8")
    return readme.split("## Production web build and serving", 1)[1].split("```powershell", 1)[1].split("```", 1)[0]


@pytest.mark.asyncio
async def test_documented_production_environment_starts_with_safe_boundaries(
    monkeypatch: pytest.MonkeyPatch, tmp_path: Path
) -> None:
    runbook = production_runbook_block()
    uvicorn_position = runbook.index("python -m uvicorn app.main:app")
    for assignment in (
        "$env:ENVIRONMENT='production'",
        "$env:SESSION_SECRET=",
        "$env:DATABASE_URL=",
        "$env:ENABLE_LEGACY_UNAUTHENTICATED_DEVICE_API='false'",
    ):
        assert 0 <= runbook.index(assignment) < uvicorn_position

    database_url = f"sqlite+aiosqlite:///{(tmp_path / 'production-smoke.db').as_posix()}"
    session_secret = secrets.token_urlsafe(48)
    monkeypatch.setenv("ENVIRONMENT", "production")
    monkeypatch.setenv("SESSION_SECRET", session_secret)
    monkeypatch.setenv("DATABASE_URL", database_url)
    monkeypatch.setenv("ENABLE_LEGACY_UNAUTHENTICATED_DEVICE_API", "false")
    get_settings.cache_clear()
    settings = get_settings()
    engine = build_engine(settings.DATABASE_URL)
    session_factory = async_sessionmaker(engine, class_=AsyncSession, expire_on_commit=False)
    password = secrets.token_urlsafe(24)

    async def session_override() -> AsyncIterator[AsyncSession]:
        async with session_factory() as session:
            yield session

    try:
        async with engine.begin() as connection:
            await connection.run_sync(Base.metadata.create_all)
        async with session_factory() as session:
            session.add(User(
                username="production.manager",
                username_normalized="production.manager",
                password_hash=hash_password(password),
                role=UserRole.PROJECT_MANAGER,
                is_active=True,
            ))
            await session.commit()

        app = create_app()
        app.dependency_overrides[get_db] = session_override
        app.dependency_overrides[get_session] = session_override
        async with AsyncClient(transport=ASGITransport(app=app), base_url="https://test") as client:
            upload = await client.get("/api/uploads/not-a-uuid")
            daily_list = await client.get("/api/daily-lists/not-a-uuid")
            login = await client.post(
                "/api/auth/login",
                json={"username": "production.manager", "password": password},
            )
    finally:
        await engine.dispose()
        get_settings.cache_clear()

    for response in (upload, daily_list):
        assert response.status_code == 404
        assert response.json() == {"detail": "Not Found"}
    assert login.status_code == 200
    assert "Secure" in login.headers["set-cookie"]

    with pytest.raises(ValidationError, match="SESSION_SECRET must be changed in production"):
        Settings(
            ENVIRONMENT="production",
            SESSION_SECRET="development-only-change-me",
            DATABASE_URL=database_url,
            ENABLE_LEGACY_UNAUTHENTICATED_DEVICE_API=False,
        )
