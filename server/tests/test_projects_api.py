"""API tests for project management endpoints."""

from collections.abc import AsyncIterator
from datetime import datetime
import uuid

import pytest
from httpx import ASGITransport, AsyncClient
from sqlalchemy.ext.asyncio import (
    AsyncSession,
    async_sessionmaker,
    create_async_engine,
)

from app.database import Base, get_db, get_session
from app.main import create_app


@pytest.fixture
async def client() -> AsyncIterator[AsyncClient]:
    """Provide an AsyncClient backed by an in-memory SQLite database."""
    engine = create_async_engine("sqlite+aiosqlite:///:memory:")
    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)

    session_factory = async_sessionmaker(engine, class_=AsyncSession, expire_on_commit=False)

    async def session_override() -> AsyncIterator[AsyncSession]:
        async with session_factory() as session:
            yield session

    app = create_app()
    app.dependency_overrides[get_db] = session_override
    app.dependency_overrides[get_session] = session_override

    async with AsyncClient(
        transport=ASGITransport(app=app),
        base_url="http://test",
    ) as async_client:
        yield async_client

    await engine.dispose()


@pytest.mark.asyncio
async def test_create_project_success(client: AsyncClient) -> None:
    """Verify POST /api/projects creates a project with trimmed name and returns 201."""
    response = await client.post("/api/projects", json={"name": "  Project Alpha  "})
    assert response.status_code == 201
    data = response.json()
    assert data["name"] == "Project Alpha"
    assert data["status"] == "ACTIVE"
    assert data["ended_at"] is None
    assert "id" in data
    assert "created_at" in data


@pytest.mark.asyncio
async def test_create_project_name_validation(client: AsyncClient) -> None:
    """Verify name validation: empty string, whitespace only, > 255 chars, and max 255 chars."""
    # Blank name
    res_blank = await client.post("/api/projects", json={"name": ""})
    assert res_blank.status_code == 422

    # Whitespace-only name
    res_space = await client.post("/api/projects", json={"name": "   "})
    assert res_space.status_code == 422

    # Exceeding 255 characters
    res_too_long = await client.post("/api/projects", json={"name": "a" * 256})
    assert res_too_long.status_code == 422

    # Exactly 255 characters
    res_max = await client.post("/api/projects", json={"name": "a" * 255})
    assert res_max.status_code == 201
    assert res_max.json()["name"] == "a" * 255


@pytest.mark.asyncio
async def test_list_projects_ordered(client: AsyncClient) -> None:
    """Verify GET /api/projects lists projects ordered by created_at then id."""
    res1 = await client.post("/api/projects", json={"name": "Project 1"})
    res2 = await client.post("/api/projects", json={"name": "Project 2"})
    res3 = await client.post("/api/projects", json={"name": "Project 3"})
    assert res1.status_code == 201
    assert res2.status_code == 201
    assert res3.status_code == 201

    list_res = await client.get("/api/projects")
    assert list_res.status_code == 200
    items = list_res.json()
    assert len(items) == 3

    for i in range(len(items) - 1):
        dt1 = datetime.fromisoformat(items[i]["created_at"])
        dt2 = datetime.fromisoformat(items[i + 1]["created_at"])
        assert (dt1, items[i]["id"]) <= (dt2, items[i + 1]["id"])


@pytest.mark.asyncio
async def test_get_project_success(client: AsyncClient) -> None:
    """Verify GET /api/projects/{project_id} returns existing project."""
    create_res = await client.post("/api/projects", json={"name": "Single Project"})
    project_id = create_res.json()["id"]

    get_res = await client.get(f"/api/projects/{project_id}")
    assert get_res.status_code == 200
    data = get_res.json()
    assert data["id"] == project_id
    assert data["name"] == "Single Project"
    assert data["status"] == "ACTIVE"


@pytest.mark.asyncio
async def test_get_project_not_found(client: AsyncClient) -> None:
    """Verify GET /api/projects/{project_id} returns stable 404 JSON for non-existent project."""
    random_id = str(uuid.uuid4())
    res = await client.get(f"/api/projects/{random_id}")
    assert res.status_code == 404
    assert res.json() == {"detail": "Project not found"}


@pytest.mark.asyncio
async def test_end_project_and_idempotency(client: AsyncClient) -> None:
    """Verify POST /api/projects/{project_id}/end transitions ACTIVE to ENDED, sets ended_at, and is idempotent."""
    create_res = await client.post("/api/projects", json={"name": "End Target Project"})
    project_id = create_res.json()["id"]

    # Initial transition from ACTIVE to ENDED
    end_res = await client.post(f"/api/projects/{project_id}/end")
    assert end_res.status_code == 200
    data_ended = end_res.json()
    assert data_ended["status"] == "ENDED"
    assert data_ended["ended_at"] is not None
    first_ended_at = data_ended["ended_at"]

    # Idempotent call on already ENDED project
    end_res_2 = await client.post(f"/api/projects/{project_id}/end")
    assert end_res_2.status_code == 200
    data_ended_2 = end_res_2.json()
    assert data_ended_2["status"] == "ENDED"
    assert data_ended_2["ended_at"] == first_ended_at


@pytest.mark.asyncio
async def test_end_project_not_found(client: AsyncClient) -> None:
    """Verify POST /api/projects/{project_id}/end returns stable 404 JSON for non-existent project."""
    random_id = str(uuid.uuid4())
    res = await client.post(f"/api/projects/{random_id}/end")
    assert res.status_code == 404
    assert res.json() == {"detail": "Project not found"}
