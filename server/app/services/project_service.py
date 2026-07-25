"""Async project service layer for project operations."""

from __future__ import annotations

from datetime import datetime, timezone
import uuid

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.models.project import Project, ProjectStatus


async def create_project(db: AsyncSession, name: str) -> Project:
    """Create and persist a new project with the given trimmed name."""
    project = Project(
        name=name.strip(),
        status=ProjectStatus.ACTIVE,
    )
    db.add(project)
    await db.commit()
    await db.refresh(project)
    return project


async def get_projects(db: AsyncSession) -> list[Project]:
    """List projects ordered by created_at ascending, then id ascending."""
    stmt = select(Project).order_by(Project.created_at.asc(), Project.id.asc())
    result = await db.execute(stmt)
    return list(result.scalars().all())


async def get_project_by_id(db: AsyncSession, project_id: uuid.UUID) -> Project | None:
    """Retrieve a project by primary key ID."""
    stmt = select(Project).where(Project.id == project_id)
    result = await db.execute(stmt)
    return result.scalar_one_or_none()


async def end_project(db: AsyncSession, project_id: uuid.UUID) -> Project | None:
    """Transition ACTIVE project to ENDED state idempotently."""
    project = await get_project_by_id(db, project_id)
    if project is None:
        return None

    if project.status == ProjectStatus.ENDED:
        return project

    project.status = ProjectStatus.ENDED
    project.ended_at = datetime.now(timezone.utc)
    db.add(project)
    await db.commit()
    await db.refresh(project)
    return project
