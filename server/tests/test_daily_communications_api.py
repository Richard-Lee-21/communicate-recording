"""API tests for project-manager-authored daily communication lists."""

from collections.abc import AsyncIterator
from datetime import date

import pytest
from httpx import ASGITransport, AsyncClient
from sqlalchemy.ext.asyncio import (
    AsyncSession,
    async_sessionmaker,
    create_async_engine,
)

from app.database import Base, get_db, get_session
from app.main import create_app
from app.models import Contact, Device, Project, Teacher, TeacherBinding


@pytest.fixture
async def api_context() -> AsyncIterator[
    tuple[AsyncClient, async_sessionmaker[AsyncSession]]
]:
    """Provide an API client and session factory backed by one in-memory database."""
    engine = create_async_engine("sqlite+aiosqlite:///:memory:")
    async with engine.begin() as connection:
        await connection.run_sync(Base.metadata.create_all)

    session_factory = async_sessionmaker(
        engine,
        class_=AsyncSession,
        expire_on_commit=False,
    )

    async def session_override() -> AsyncIterator[AsyncSession]:
        async with session_factory() as session:
            yield session

    app = create_app()
    app.dependency_overrides[get_db] = session_override
    app.dependency_overrides[get_session] = session_override

    async with AsyncClient(
        transport=ASGITransport(app=app),
        base_url="http://test",
    ) as client:
        yield client, session_factory

    await engine.dispose()


async def seed_project(
    session_factory: async_sessionmaker[AsyncSession],
    *,
    project_name: str = "Project",
    teacher_name: str = "Teacher",
) -> tuple[Project, Teacher, list[Contact]]:
    """Create one project, teacher and two ordered contacts for API tests."""
    async with session_factory() as session:
        project = Project(name=project_name)
        teacher = Teacher(name=teacher_name)
        session.add_all([project, teacher])
        await session.flush()
        contacts = [
            Contact(
                project_id=project.id,
                assigned_teacher_id=teacher.id,
                name=name,
                phone_number=phone,
                queue_order=index,
            )
            for index, (name, phone) in enumerate(
                [("A", "13800138000"), ("B", "13800138001")],
                start=1,
            )
        ]
        session.add_all(contacts)
        await session.commit()
        return project, teacher, contacts


@pytest.mark.asyncio
async def test_create_and_get_daily_list_preserves_manager_order(
    api_context: tuple[AsyncClient, async_sessionmaker[AsyncSession]],
) -> None:
    """The API must preserve the exact order supplied by the project manager."""
    client, session_factory = api_context
    project, teacher, contacts = await seed_project(session_factory)
    payload = {
        "teacher_id": str(teacher.id),
        "business_date": "2026-07-31",
        "created_by": "项目经理王",
        "contact_ids": [str(contacts[1].id), str(contacts[0].id)],
    }

    response = await client.post(
        f"/api/projects/{project.id}/daily-lists",
        json=payload,
    )

    assert response.status_code == 201
    body = response.json()
    assert body["project_id"] == str(project.id)
    assert body["teacher_id"] == str(teacher.id)
    assert body["business_date"] == "2026-07-31"
    assert [item["position"] for item in body["items"]] == [1, 2]
    assert [item["contact"]["name"] for item in body["items"]] == ["B", "A"]
    assert [item["status"] for item in body["items"]] == ["PENDING", "PENDING"]
    assert body["communicated_contact_count"] == 0
    assert body["completed_round_count"] == 0

    by_id = await client.get(f"/api/daily-lists/{body['id']}")
    assert by_id.status_code == 200
    assert by_id.json() == body

    by_teacher = await client.get(
        f"/api/teachers/{teacher.id}/daily-lists/{date(2026, 7, 31).isoformat()}"
    )
    assert by_teacher.status_code == 200
    assert by_teacher.json() == body


@pytest.mark.asyncio
async def test_create_daily_list_rejects_duplicate_contacts_and_duplicate_date(
    api_context: tuple[AsyncClient, async_sessionmaker[AsyncSession]],
) -> None:
    """Duplicate contacts are invalid and a project/teacher/date can have one list."""
    client, session_factory = api_context
    project, teacher, contacts = await seed_project(session_factory)
    duplicate_payload = {
        "teacher_id": str(teacher.id),
        "business_date": "2026-07-31",
        "created_by": "项目经理王",
        "contact_ids": [str(contacts[0].id), str(contacts[0].id)],
    }
    duplicate_contacts = await client.post(
        f"/api/projects/{project.id}/daily-lists",
        json=duplicate_payload,
    )
    assert duplicate_contacts.status_code == 422

    valid_payload = duplicate_payload | {
        "contact_ids": [str(contact.id) for contact in contacts]
    }
    first = await client.post(
        f"/api/projects/{project.id}/daily-lists",
        json=valid_payload,
    )
    assert first.status_code == 201

    repeated = await client.post(
        f"/api/projects/{project.id}/daily-lists",
        json=valid_payload,
    )
    assert repeated.status_code == 409
    assert repeated.json() == {
        "detail": "Daily communication list already exists for project, teacher and date"
    }


@pytest.mark.asyncio
async def test_create_daily_list_rejects_contact_from_another_project(
    api_context: tuple[AsyncClient, async_sessionmaker[AsyncSession]],
) -> None:
    """Every list item must reference a contact from the route project."""
    client, session_factory = api_context
    project, teacher, contacts = await seed_project(session_factory)
    other_project, _, other_contacts = await seed_project(
        session_factory,
        project_name="Other",
        teacher_name="Other teacher",
    )
    assert other_project.id != project.id

    response = await client.post(
        f"/api/projects/{project.id}/daily-lists",
        json={
            "teacher_id": str(teacher.id),
            "business_date": "2026-07-31",
            "created_by": "项目经理王",
            "contact_ids": [str(contacts[0].id), str(other_contacts[0].id)],
        },
    )

    assert response.status_code == 409
    assert response.json() == {
        "detail": "All contacts must belong to the requested project"
    }


@pytest.mark.asyncio
async def test_bound_device_can_load_its_teacher_daily_list(
    api_context: tuple[AsyncClient, async_sessionmaker[AsyncSession]],
) -> None:
    """A work phone resolves today's list through its active teacher binding."""
    client, session_factory = api_context
    project, teacher, contacts = await seed_project(session_factory)
    created = await client.post(
        f"/api/projects/{project.id}/daily-lists",
        json={
            "teacher_id": str(teacher.id),
            "business_date": "2026-07-31",
            "created_by": "项目经理王",
            "contact_ids": [str(contact.id) for contact in contacts],
        },
    )
    assert created.status_code == 201

    async with session_factory() as session:
        device = Device(device_key="oppo-a1i-001", name="工作机")
        session.add(device)
        await session.flush()
        session.add(
            TeacherBinding(
                project_id=project.id,
                teacher_id=teacher.id,
                device_id=device.id,
            )
        )
        await session.commit()
        device_id = device.id

    response = await client.get(
        f"/api/devices/{device_id}/daily-lists/2026-07-31"
    )

    assert response.status_code == 200
    assert response.json()["id"] == created.json()["id"]
