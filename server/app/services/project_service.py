"""Async project service layer with query-time membership authorization."""

from __future__ import annotations

from datetime import datetime, timezone
import uuid

from sqlalchemy import Select, select, update
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession
from sqlalchemy.orm import selectinload

from app.models.auth import User, UserRole
from app.models.project import Project, ProjectStatus
from app.models.project_membership import ProjectMembership, ProjectMembershipRole
from app.services.auth_service import normalize_username
from app.services.audit_service import record_audit_event


def _authorized_project_statement(actor: User) -> Select[tuple[Project]]:
    stmt = select(Project)
    if actor.role != UserRole.SYSTEM_ADMIN:
        stmt = stmt.join(
            ProjectMembership,
            (ProjectMembership.project_id == Project.id)
            & (ProjectMembership.user_id == actor.id)
            & ProjectMembership.is_active.is_(True),
        )
    return stmt


async def create_project(db: AsyncSession, name: str, actor: User) -> Project:
    """Create a project, its owner membership, and audit event atomically."""
    project = Project(name=name.strip(), status=ProjectStatus.ACTIVE)
    db.add(project)
    await db.flush()
    db.add(ProjectMembership(project_id=project.id, user_id=actor.id, role=ProjectMembershipRole.OWNER))
    db.add(record_audit_event(
        project_id=project.id,
        actor_user_id=actor.id,
        action="PROJECT_CREATED",
        target_type="PROJECT",
        target_id=project.id,
        details_json={
            "before": None,
            "after": {"name": project.name, "status": ProjectStatus.ACTIVE.value},
        },
    ))
    await db.commit()
    await db.refresh(project)
    return project


async def get_projects(db: AsyncSession, actor: User) -> list[Project]:
    """List only projects authorized for the actor, enforced in SQL."""
    result = await db.execute(_authorized_project_statement(actor).order_by(Project.created_at.asc(), Project.id.asc()))
    return list(result.scalars().all())


async def get_project_by_id(db: AsyncSession, project_id: uuid.UUID, actor: User) -> Project | None:
    """Return a project only when query-time authorization permits it."""
    result = await db.execute(_authorized_project_statement(actor).where(Project.id == project_id))
    return result.scalar_one_or_none()


async def get_memberships(db: AsyncSession, project_id: uuid.UUID, actor: User) -> list[ProjectMembership] | None:
    """List active memberships only after the project authorization query succeeds."""
    if await get_project_by_id(db, project_id, actor) is None:
        return None
    result = await db.execute(
        select(ProjectMembership)
        .options(selectinload(ProjectMembership.user))
        .where(ProjectMembership.project_id == project_id, ProjectMembership.is_active.is_(True))
        .order_by(ProjectMembership.created_at.asc(), ProjectMembership.id.asc())
    )
    return list(result.scalars().all())


async def _actor_membership(db: AsyncSession, project_id: uuid.UUID, actor: User) -> ProjectMembership | None:
    result = await db.execute(
        select(ProjectMembership).where(
            ProjectMembership.project_id == project_id,
            ProjectMembership.user_id == actor.id,
            ProjectMembership.is_active.is_(True),
        )
    )
    return result.scalar_one_or_none()


async def _require_project_for_mutation(db: AsyncSession, project_id: uuid.UUID, actor: User) -> Project | None:
    return await get_project_by_id(db, project_id, actor)


async def _authorize_project_mutation(
    db: AsyncSession, project_id: uuid.UUID, actor: User
) -> tuple[str, Project | None]:
    """Authorize a lifecycle or membership mutation without mutating the project."""
    project = await _require_project_for_mutation(db, project_id, actor)
    if project is None:
        return "not_found", None
    if actor.role == UserRole.SYSTEM_ADMIN:
        return "authorized", project
    membership = await _actor_membership(db, project_id, actor)
    if membership is None:
        return "not_found", None
    if membership.role != ProjectMembershipRole.OWNER:
        return "forbidden", None
    return "authorized", project


async def _serialize_project_mutation(db: AsyncSession, project_id: uuid.UUID) -> bool:
    """Acquire a cross-process write lock for one project before mutation checks.

    PostgreSQL locks the project row for the transaction. SQLite ignores
    ``FOR UPDATE``, but this no-op write starts its database write transaction,
    serializing competing mutation preflight checks across server processes.
    """
    result = await db.execute(
        update(Project)
        .where(Project.id == project_id)
        .values(id=Project.id)
        .execution_options(synchronize_session=False)
    )
    return result.rowcount == 1


async def add_member(
    db: AsyncSession,
    project_id: uuid.UUID,
    username: str,
    role: ProjectMembershipRole,
    actor: User,
) -> tuple[str, ProjectMembership | None]:
    """Add or reactivate a manager membership after owner/admin authorization."""
    authorization, project = await _authorize_project_mutation(db, project_id, actor)
    if authorization != "authorized":
        return authorization, None
    if role == ProjectMembershipRole.OWNER and actor.role != UserRole.SYSTEM_ADMIN:
        return "forbidden", None
    if not await _serialize_project_mutation(db, project_id):
        return "not_found", None
    authorization, project = await _authorize_project_mutation(db, project_id, actor)
    if authorization != "authorized":
        return authorization, None
    candidate = (await db.execute(select(User).where(User.username_normalized == normalize_username(username)))).scalar_one_or_none()
    if candidate is None or not candidate.is_active or candidate.role != UserRole.PROJECT_MANAGER:
        return "invalid_candidate", None
    target = (
        await db.execute(
            select(ProjectMembership)
            .where(ProjectMembership.project_id == project_id, ProjectMembership.user_id == candidate.id)
            .with_for_update()
        )
    ).scalar_one_or_none()
    if target is not None and target.is_active:
        return "duplicate", None
    before = None if target is None else {
        "user_id": str(candidate.id),
        "role": target.role.value,
        "is_active": False,
    }
    if target is None:
        target = ProjectMembership(project_id=project_id, user_id=candidate.id, role=role)
        try:
            async with db.begin_nested():
                db.add(target)
                await db.flush()
        except IntegrityError:
            return "duplicate", None
    else:
        target.role = role
        target.is_active = True
        target.deactivated_at = None
    db.add(record_audit_event(
        project_id=project_id,
        actor_user_id=actor.id,
        action="MEMBER_ADDED",
        target_type="USER",
        target_id=candidate.id,
        details_json={
            "before": before,
            "after": {
                "user_id": str(candidate.id),
                "username": candidate.username,
                "role": role.value,
                "is_active": True,
            },
        },
    ))
    await db.commit()
    await db.refresh(target)
    await db.refresh(target, attribute_names=["user"])
    return "created", target


async def remove_member(db: AsyncSession, project_id: uuid.UUID, user_id: uuid.UUID, actor: User) -> str:
    """Deactivate a membership while protecting owners and recording an audit event."""
    authorization, project = await _authorize_project_mutation(db, project_id, actor)
    if authorization != "authorized":
        return authorization
    if not await _serialize_project_mutation(db, project_id):
        return "not_found"
    authorization, project = await _authorize_project_mutation(db, project_id, actor)
    if authorization != "authorized":
        return authorization
    active_owners = list(
        (
            await db.execute(
                select(ProjectMembership)
                .where(
                    ProjectMembership.project_id == project_id,
                    ProjectMembership.role == ProjectMembershipRole.OWNER,
                    ProjectMembership.is_active.is_(True),
                )
                .with_for_update()
            )
        ).scalars()
    )
    target = next((owner for owner in active_owners if owner.user_id == user_id), None)
    if target is None:
        target = (
            await db.execute(
                select(ProjectMembership)
                .where(
                    ProjectMembership.project_id == project_id,
                    ProjectMembership.user_id == user_id,
                    ProjectMembership.is_active.is_(True),
                )
                .with_for_update()
            )
        ).scalar_one_or_none()
    if target is None:
        return "not_found"
    if target.role == ProjectMembershipRole.OWNER:
        if actor.role != UserRole.SYSTEM_ADMIN:
            return "forbidden"
        if len(active_owners) <= 1:
            return "forbidden"
    target.is_active = False
    target.deactivated_at = datetime.now(timezone.utc)
    membership_state = {
        "user_id": str(user_id),
        "role": target.role.value,
    }
    db.add(record_audit_event(
        project_id=project_id,
        actor_user_id=actor.id,
        action="MEMBER_REMOVED",
        target_type="USER",
        target_id=user_id,
        details_json={
            "before": {**membership_state, "is_active": True},
            "after": {**membership_state, "is_active": False},
        },
    ))
    await db.commit()
    return "removed"


async def end_project(db: AsyncSession, project_id: uuid.UUID, actor: User) -> tuple[str, Project | None]:
    """End an authorized owner/admin project idempotently and audit its first transition."""
    authorization, project = await _authorize_project_mutation(db, project_id, actor)
    if authorization != "authorized":
        return authorization, None
    if not await _serialize_project_mutation(db, project_id):
        return "not_found", None
    authorization, project = await _authorize_project_mutation(db, project_id, actor)
    if authorization != "authorized":
        return authorization, None
    ended_at = datetime.now(timezone.utc)
    transitioned = await db.execute(
        update(Project)
        .where(Project.id == project_id, Project.status == ProjectStatus.ACTIVE)
        .values(status=ProjectStatus.ENDED, ended_at=ended_at)
        .execution_options(synchronize_session=False)
    )
    if transitioned.rowcount == 0:
        await db.refresh(project)
        return "ended", project
    db.add(record_audit_event(
        project_id=project_id,
        actor_user_id=actor.id,
        action="PROJECT_ENDED",
        target_type="PROJECT",
        target_id=project_id,
        details_json={
            "before": {"status": ProjectStatus.ACTIVE.value, "ended_at": None},
            "after": {
                "status": ProjectStatus.ENDED.value,
                "ended_at": ended_at.isoformat(),
            },
        },
    ))
    await db.commit()
    await db.refresh(project)
    return "ended", project
