"""Membership authorization, collaboration, and audit behavior."""

from __future__ import annotations

from collections.abc import AsyncIterator
from dataclasses import dataclass
import asyncio
import secrets
import uuid
from datetime import timezone

import pytest
from httpx import ASGITransport, AsyncClient
from sqlalchemy import select, update
from sqlalchemy import event
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

from app.database import Base, build_engine, get_db, get_session
from app.main import create_app
from app.models.auth import User, UserRole
from app.models.audit_event import AuditEvent
from app.models.project import Project, ProjectStatus
from app.models.project_membership import ProjectMembership, ProjectMembershipRole
from app.security import hash_password
from app.services.auth_service import normalize_username
from app.services import project_service


@dataclass
class Harness:
    app: object
    session_factory: async_sessionmaker[AsyncSession]


@pytest.fixture
async def harness() -> AsyncIterator[Harness]:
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
    yield Harness(app, session_factory)
    await engine.dispose()


async def add_user(harness: Harness, username: str, *, role: UserRole = UserRole.PROJECT_MANAGER, active: bool = True) -> tuple[User, str]:
    password = secrets.token_urlsafe(24)
    user = User(username=username, username_normalized=normalize_username(username), password_hash=hash_password(password), role=role, is_active=active)
    async with harness.session_factory() as session:
        session.add(user)
        await session.commit()
        await session.refresh(user)
    return user, password


async def logged_in(harness: Harness, username: str, password: str) -> tuple[AsyncClient, str]:
    client = AsyncClient(transport=ASGITransport(harness.app), base_url="http://test")
    response = await client.post("/api/auth/login", json={"username": username, "password": password})
    assert response.status_code == 200
    return client, response.json()["csrf_token"]


def csrf_headers(token: str) -> dict[str, str]:
    return {"X-CSRF-Token": token}


@pytest.mark.asyncio
async def test_membership_authorizes_projects_and_hides_cross_project_access(harness: Harness) -> None:
    owner_user, owner_password = await add_user(harness, "owner")
    collaborator_user, collaborator_password = await add_user(harness, "collaborator")
    outsider_user, outsider_password = await add_user(harness, "outsider")
    owner, owner_csrf = await logged_in(harness, "owner", owner_password)
    collaborator, collaborator_csrf = await logged_in(harness, "collaborator", collaborator_password)
    outsider, outsider_csrf = await logged_in(harness, "outsider", outsider_password)

    created = await owner.post("/api/projects", json={"name": "Alpha"}, headers=csrf_headers(owner_csrf))
    assert created.status_code == 201
    project_id = created.json()["id"]
    assert len((await owner.get("/api/projects")).json()) == 1
    assert (await outsider.get(f"/api/projects/{project_id}")).status_code == 404
    assert (await outsider.post(f"/api/projects/{project_id}/end", headers=csrf_headers(outsider_csrf))).status_code == 404
    assert (await outsider.get(f"/api/projects/{project_id}/members")).status_code == 404
    added = await owner.post(f"/api/projects/{project_id}/members", json={"username": "collaborator"}, headers=csrf_headers(owner_csrf))
    assert added.status_code == 201
    assert (await collaborator.get(f"/api/projects/{project_id}")).status_code == 200
    listed_members = await owner.get(f"/api/projects/{project_id}/members")
    assert listed_members.status_code == 200
    assert {member["username"] for member in listed_members.json()} == {"owner", "collaborator"}
    assert (await collaborator.post(f"/api/projects/{project_id}/members", json={"username": "outsider"}, headers=csrf_headers(collaborator_csrf))).status_code == 403
    assert (await collaborator.post(f"/api/projects/{project_id}/end", headers=csrf_headers(collaborator_csrf))).status_code == 403
    assert (await collaborator.delete(f"/api/projects/{project_id}/members/{owner_user.id}", headers=csrf_headers(collaborator_csrf))).status_code == 403
    for client in (owner, collaborator, outsider):
        await client.aclose()


@pytest.mark.asyncio
async def test_membership_validation_ownership_safety_and_audit_events(harness: Harness) -> None:
    owner_user, owner_password = await add_user(harness, "owner")
    manager_user, manager_password = await add_user(harness, "manager")
    inactive_user, _ = await add_user(harness, "inactive", active=False)
    admin_user, admin_password = await add_user(harness, "admin", role=UserRole.SYSTEM_ADMIN)
    owner, owner_csrf = await logged_in(harness, "owner", owner_password)
    manager, manager_csrf = await logged_in(harness, "manager", manager_password)
    admin, admin_csrf = await logged_in(harness, "admin", admin_password)
    created = await owner.post("/api/projects", json={"name": "Audit"}, headers=csrf_headers(owner_csrf))
    project_id = created.json()["id"]

    assert (await owner.post(f"/api/projects/{project_id}/members", json={"username": "missing"}, headers=csrf_headers(owner_csrf))).status_code == 422
    assert (await owner.post(f"/api/projects/{project_id}/members", json={"username": "inactive"}, headers=csrf_headers(owner_csrf))).status_code == 422
    assert (await owner.post(f"/api/projects/{project_id}/members", json={"username": "admin"}, headers=csrf_headers(owner_csrf))).status_code == 422
    assert (await owner.post(f"/api/projects/{project_id}/members", json={"username": "manager"})).status_code == 403
    assert (await owner.post(f"/api/projects/{project_id}/members", json={"username": "manager"}, headers=csrf_headers(owner_csrf))).status_code == 201
    assert (await owner.post(f"/api/projects/{project_id}/members", json={"username": "manager"}, headers=csrf_headers(owner_csrf))).status_code == 409
    assert (await manager.delete(f"/api/projects/{project_id}/members/{owner_user.id}", headers=csrf_headers(manager_csrf))).status_code == 403
    assert (await owner.delete(f"/api/projects/{project_id}/members/{owner_user.id}", headers=csrf_headers(owner_csrf))).status_code == 403
    assert (await admin.delete(f"/api/projects/{project_id}/members/{manager_user.id}", headers=csrf_headers(admin_csrf))).status_code == 204

    from app.models.audit_event import AuditEvent
    from app.models.project_membership import ProjectMembership, ProjectMembershipRole

    async with harness.session_factory() as session:
        owner_membership = (await session.execute(select(ProjectMembership).where(ProjectMembership.project_id == uuid.UUID(project_id), ProjectMembership.user_id == owner_user.id))).scalar_one()
        assert owner_membership.role == ProjectMembershipRole.OWNER
        assert owner_membership.is_active is True
        events = (
            await session.execute(
                select(AuditEvent)
                .where(AuditEvent.project_id == uuid.UUID(project_id))
                .order_by(AuditEvent.occurred_at)
            )
        ).scalars().all()
    assert [(event.action, event.details_json) for event in events] == [
        (
            "PROJECT_CREATED",
            {"before": None, "after": {"name": "Audit", "status": "ACTIVE"}},
        ),
        (
            "MEMBER_ADDED",
            {
                "before": None,
                "after": {
                    "user_id": str(manager_user.id),
                    "username": "manager",
                    "role": "MANAGER",
                    "is_active": True,
                },
            },
        ),
        (
            "MEMBER_REMOVED",
            {
                "before": {
                    "user_id": str(manager_user.id),
                    "role": "MANAGER",
                    "is_active": True,
                },
                "after": {
                    "user_id": str(manager_user.id),
                    "role": "MANAGER",
                    "is_active": False,
                },
            },
        ),
    ]
    for client in (owner, manager, admin):
        await client.aclose()


@pytest.mark.asyncio
async def test_admin_can_view_all_and_end_with_audit(harness: Harness) -> None:
    owner_user, owner_password = await add_user(harness, "owner")
    admin_user, admin_password = await add_user(harness, "admin", role=UserRole.SYSTEM_ADMIN)
    owner, owner_csrf = await logged_in(harness, "owner", owner_password)
    admin, admin_csrf = await logged_in(harness, "admin", admin_password)
    project_id = (await owner.post("/api/projects", json={"name": "Admin"}, headers=csrf_headers(owner_csrf))).json()["id"]
    assert len((await admin.get("/api/projects")).json()) == 1
    ended_response = await admin.post(f"/api/projects/{project_id}/end", headers=csrf_headers(admin_csrf))
    assert ended_response.status_code == 200
    from app.models.audit_event import AuditEvent
    async with harness.session_factory() as session:
        events = (await session.execute(select(AuditEvent).where(AuditEvent.project_id == uuid.UUID(project_id)).order_by(AuditEvent.occurred_at))).scalars().all()
    assert [(event.action, event.details_json) for event in events] == [
        ("PROJECT_CREATED", {"before": None, "after": {"name": "Admin", "status": "ACTIVE"}}),
        (
            "PROJECT_ENDED",
            {
                "before": {"status": "ACTIVE", "ended_at": None},
                "after": {
                    "status": "ENDED",
                    "ended_at": ended_response.json()["ended_at"].replace("Z", "+00:00"),
                },
            },
        ),
    ]
    await owner.aclose()
    await admin.aclose()


@pytest.mark.asyncio
async def test_only_admin_can_add_an_owner_to_repair_project_ownership(harness: Harness) -> None:
    owner_user, owner_password = await add_user(harness, "owner")
    repair_user, _ = await add_user(harness, "repair-owner")
    admin_user, admin_password = await add_user(harness, "admin", role=UserRole.SYSTEM_ADMIN)
    owner, owner_csrf = await logged_in(harness, "owner", owner_password)
    admin, admin_csrf = await logged_in(harness, "admin", admin_password)
    project_id = (await owner.post("/api/projects", json={"name": "Repair"}, headers=csrf_headers(owner_csrf))).json()["id"]

    denied = await owner.post(
        f"/api/projects/{project_id}/members",
        json={"username": "repair-owner", "role": "OWNER"},
        headers=csrf_headers(owner_csrf),
    )
    repaired = await admin.post(
        f"/api/projects/{project_id}/members",
        json={"username": "repair-owner", "role": "OWNER"},
        headers=csrf_headers(admin_csrf),
    )
    removed_original = await admin.delete(
        f"/api/projects/{project_id}/members/{owner_user.id}",
        headers=csrf_headers(admin_csrf),
    )

    assert denied.status_code == 403
    assert repaired.status_code == 201
    assert repaired.json()["role"] == "OWNER"
    assert removed_original.status_code == 204
    async with harness.session_factory() as session:
        active_owners = (
            await session.execute(
                select(ProjectMembership).where(
                    ProjectMembership.project_id == uuid.UUID(project_id),
                    ProjectMembership.role == ProjectMembershipRole.OWNER,
                    ProjectMembership.is_active.is_(True),
                )
            )
        ).scalars().all()
    assert [membership.user_id for membership in active_owners] == [repair_user.id]
    await owner.aclose()
    await admin.aclose()


@pytest.mark.asyncio
async def test_reactivated_member_audit_records_inactive_before_state(harness: Harness) -> None:
    owner_user, owner_password = await add_user(harness, "owner")
    manager_user, _ = await add_user(harness, "manager")
    owner, owner_csrf = await logged_in(harness, "owner", owner_password)
    project_id = uuid.UUID((await owner.post("/api/projects", json={"name": "Reactivate"}, headers=csrf_headers(owner_csrf))).json()["id"])
    assert (await owner.post(f"/api/projects/{project_id}/members", json={"username": "manager"}, headers=csrf_headers(owner_csrf))).status_code == 201
    assert (await owner.delete(f"/api/projects/{project_id}/members/{manager_user.id}", headers=csrf_headers(owner_csrf))).status_code == 204
    assert (await owner.post(f"/api/projects/{project_id}/members", json={"username": "manager", "role": "MANAGER"}, headers=csrf_headers(owner_csrf))).status_code == 201

    async with harness.session_factory() as session:
        event = (
            await session.execute(
                select(AuditEvent)
                .where(AuditEvent.project_id == project_id, AuditEvent.action == "MEMBER_ADDED")
                .order_by(AuditEvent.occurred_at.desc())
            )
        ).scalars().first()
    assert event is not None
    assert event.details_json == {
        "before": {"user_id": str(manager_user.id), "role": "MANAGER", "is_active": False},
        "after": {
            "user_id": str(manager_user.id),
            "username": "manager",
            "role": "MANAGER",
            "is_active": True,
        },
    }
    await owner.aclose()


async def seed_file_backed_project(
    tmp_path, *, owner_count: int = 1
) -> tuple[async_sessionmaker[AsyncSession], Project, User, list[User]]:
    engine = build_engine(f"sqlite+aiosqlite:///{tmp_path / 'project-concurrency.db'}")
    async with engine.begin() as connection:
        await connection.run_sync(Base.metadata.create_all)
    factory = async_sessionmaker(engine, class_=AsyncSession, expire_on_commit=False)
    admin = User(username="admin", username_normalized="admin", password_hash=hash_password("password"), role=UserRole.SYSTEM_ADMIN, is_active=True)
    owners = [
        User(username=f"owner-{number}", username_normalized=f"owner-{number}", password_hash=hash_password("password"), role=UserRole.PROJECT_MANAGER, is_active=True)
        for number in range(owner_count)
    ]
    async with factory() as session:
        project = Project(name="Concurrent")
        session.add_all([project, admin, *owners])
        await session.flush()
        session.add_all([ProjectMembership(project_id=project.id, user_id=owner.id, role=ProjectMembershipRole.OWNER) for owner in owners])
        await session.commit()
        await session.refresh(project)
        await session.refresh(admin)
    return factory, project, admin, owners


@pytest.mark.asyncio
async def test_member_lookup_uses_casefolded_username(harness: Harness) -> None:
    owner, owner_password = await add_user(harness, "owner")
    candidate, _ = await add_user(harness, "straße")
    owner_client, csrf = await logged_in(harness, "owner", owner_password)
    project_id = (await owner_client.post("/api/projects", json={"name": "Casefold"}, headers=csrf_headers(csrf))).json()["id"]
    response = await owner_client.post(f"/api/projects/{project_id}/members", json={"username": "strasse"}, headers=csrf_headers(csrf))
    assert response.status_code == 201
    assert response.json()["user_id"] == str(candidate.id)
    assert response.json()["username"] == "straße"
    await owner_client.aclose()


@pytest.mark.asyncio
async def test_outsider_mutation_does_not_serialize_the_project(harness: Harness) -> None:
    owner, owner_password = await add_user(harness, "owner")
    outsider, outsider_password = await add_user(harness, "outsider")
    owner_client, owner_csrf = await logged_in(harness, "owner", owner_password)
    project_id = uuid.UUID((await owner_client.post("/api/projects", json={"name": "Private"}, headers=csrf_headers(owner_csrf))).json()["id"])
    writes: list[str] = []

    @event.listens_for(harness.session_factory.kw["bind"].sync_engine, "before_cursor_execute")
    def capture_project_writes(_connection, _cursor, statement, _parameters, _context, _executemany) -> None:
        if statement.lstrip().upper().startswith("UPDATE PROJECTS"):
            writes.append(statement)

    try:
        async with harness.session_factory() as session:
            assert await project_service.remove_member(session, project_id, owner.id, outsider) == "not_found"
            await session.rollback()
    finally:
        event.remove(harness.session_factory.kw["bind"].sync_engine, "before_cursor_execute", capture_project_writes)
    assert writes == []
    await owner_client.aclose()


@pytest.mark.asyncio
async def test_file_backed_concurrent_member_add_returns_created_and_duplicate(tmp_path) -> None:
    factory, project, admin, owners = await seed_file_backed_project(tmp_path)
    manager = User(username="manager", username_normalized="manager", password_hash=hash_password("password"), role=UserRole.PROJECT_MANAGER, is_active=True)
    async with factory() as session:
        session.add(manager)
        await session.commit()
        await session.refresh(manager)
    async with factory() as writer, factory() as first, factory() as second:
        await writer.execute(update(Project).where(Project.id == project.id).values(name=Project.name))
        first_task = asyncio.create_task(project_service.add_member(first, project.id, "manager", ProjectMembershipRole.MANAGER, admin))
        second_task = asyncio.create_task(project_service.add_member(second, project.id, "manager", ProjectMembershipRole.MANAGER, admin))
        await asyncio.sleep(0.05)
        await writer.commit()
        outcomes = await asyncio.gather(first_task, second_task)
    assert sorted(outcome[0] for outcome in outcomes) == ["created", "duplicate"]
    async with factory() as session:
        memberships = (await session.execute(select(ProjectMembership).where(ProjectMembership.project_id == project.id, ProjectMembership.user_id == manager.id, ProjectMembership.is_active.is_(True)))).scalars().all()
    assert len(memberships) == 1


@pytest.mark.asyncio
async def test_file_backed_concurrent_owner_removal_keeps_an_active_owner(tmp_path) -> None:
    factory, project, admin, owners = await seed_file_backed_project(tmp_path, owner_count=2)
    async with factory() as writer, factory() as first, factory() as second:
        await writer.execute(update(Project).where(Project.id == project.id).values(name=Project.name))
        first_task = asyncio.create_task(project_service.remove_member(first, project.id, owners[0].id, admin))
        second_task = asyncio.create_task(project_service.remove_member(second, project.id, owners[1].id, admin))
        await asyncio.sleep(0.05)
        await writer.commit()
        outcomes = await asyncio.gather(first_task, second_task)
    assert sorted(outcomes) == ["forbidden", "removed"]
    async with factory() as session:
        active_owners = (await session.execute(select(ProjectMembership).where(ProjectMembership.project_id == project.id, ProjectMembership.role == ProjectMembershipRole.OWNER, ProjectMembership.is_active.is_(True)))).scalars().all()
    assert len(active_owners) == 1


@pytest.mark.asyncio
async def test_concurrent_project_end_writes_one_audit_event(tmp_path) -> None:
    factory, project, admin, owners = await seed_file_backed_project(tmp_path)
    async with factory() as first, factory() as second:
        outcomes = await asyncio.gather(
            project_service.end_project(first, project.id, admin),
            project_service.end_project(second, project.id, admin),
        )
    assert [outcome[0] for outcome in outcomes] == ["ended", "ended"]
    async with factory() as session:
        events = (await session.execute(select(AuditEvent).where(AuditEvent.project_id == project.id, AuditEvent.action == "PROJECT_ENDED"))).scalars().all()
        ended = await session.get(Project, project.id)
    assert len(events) == 1
    assert ended is not None and ended.status == ProjectStatus.ENDED
    assert events[0].details_json == {
        "before": {"status": "ACTIVE", "ended_at": None},
        "after": {
            "status": "ENDED",
            "ended_at": ended.ended_at.replace(tzinfo=timezone.utc).isoformat(),
        },
    }
