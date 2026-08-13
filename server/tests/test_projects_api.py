"""Authenticated API tests for project-management endpoints."""

from __future__ import annotations

from collections.abc import AsyncIterator
from dataclasses import dataclass
import secrets
import uuid

import pytest
from httpx import ASGITransport, AsyncClient
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

from app.database import Base, get_db, get_session
from app.main import create_app
from app.models.auth import User, UserRole
from app.security import hash_password


@dataclass
class ProjectClient:
    client: AsyncClient
    session_factory: async_sessionmaker[AsyncSession]


@pytest.fixture
async def project_client() -> AsyncIterator[ProjectClient]:
    engine = create_async_engine("sqlite+aiosqlite:///:memory:")
    async with engine.begin() as connection:
        await connection.run_sync(Base.metadata.create_all)
    session_factory = async_sessionmaker(engine, class_=AsyncSession, expire_on_commit=False)

    async def session_override() -> AsyncIterator[AsyncSession]:
        async with session_factory() as session:
            yield session

    app = create_app()
    app.dependency_overrides[get_db] = session_override
    app.dependency_overrides[get_session] = session_override
    async with AsyncClient(transport=ASGITransport(app=app), base_url="http://test") as client:
        yield ProjectClient(client, session_factory)
    await engine.dispose()


async def create_user(project_client: ProjectClient, username: str, role: UserRole = UserRole.PROJECT_MANAGER) -> tuple[User, str]:
    password = secrets.token_urlsafe(24)
    user = User(username=username, username_normalized=username.lower(), password_hash=hash_password(password), role=role, is_active=True)
    async with project_client.session_factory() as session:
        session.add(user)
        await session.commit()
        await session.refresh(user)
    return user, password


async def login(project_client: ProjectClient, username: str, password: str) -> tuple[AsyncClient, str]:
    client = AsyncClient(transport=project_client.client._transport, base_url="http://test")
    response = await client.post("/api/auth/login", json={"username": username, "password": password})
    assert response.status_code == 200
    return client, response.json()["csrf_token"]


def csrf_headers(token: str) -> dict[str, str]:
    return {"X-CSRF-Token": token}


@pytest.mark.asyncio
async def test_projects_require_authentication_and_csrf(project_client: ProjectClient) -> None:
    assert (await project_client.client.get("/api/projects")).status_code == 401
    user, password = await create_user(project_client, "owner")
    owner, csrf = await login(project_client, user.username, password)
    assert (await owner.post("/api/projects", json={"name": "Alpha"})).status_code == 403
    created = await owner.post("/api/projects", json={"name": "  Alpha  "}, headers=csrf_headers(csrf))
    assert created.status_code == 201
    assert created.json()["name"] == "Alpha"
    await owner.aclose()


@pytest.mark.asyncio
async def test_project_name_validation_and_lifecycle_are_owner_scoped(project_client: ProjectClient) -> None:
    user, password = await create_user(project_client, "owner")
    owner, csrf = await login(project_client, user.username, password)
    for name in ("", "   ", "a" * 256):
        assert (await owner.post("/api/projects", json={"name": name}, headers=csrf_headers(csrf))).status_code == 422
    created = await owner.post("/api/projects", json={"name": "End target"}, headers=csrf_headers(csrf))
    project_id = created.json()["id"]
    first_end = await owner.post(f"/api/projects/{project_id}/end", headers=csrf_headers(csrf))
    assert first_end.status_code == 200
    assert first_end.json()["status"] == "ENDED"
    second_end = await owner.post(f"/api/projects/{project_id}/end", headers=csrf_headers(csrf))
    assert second_end.status_code == 200
    assert second_end.json()["ended_at"] == first_end.json()["ended_at"]
    assert (await owner.get(f"/api/projects/{uuid.uuid4()}")).json() == {"detail": "Project not found"}
    await owner.aclose()
