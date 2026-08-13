"""Authorized project-management endpoints."""

from __future__ import annotations

from typing import Annotated
import uuid

from fastapi import APIRouter, Depends, HTTPException, Response, status
from sqlalchemy.ext.asyncio import AsyncSession

from app.database import get_db
from app.models.auth import User, WebSession
from app.routes.auth import get_current_user, require_csrf
from app.schemas.project import ProjectCreate, ProjectMemberCreate, ProjectMemberResponse, ProjectResponse
from app.services import project_service

router = APIRouter(prefix="/api/projects", tags=["projects"])


def _not_found() -> HTTPException:
    return HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Project not found")


@router.post("", response_model=ProjectResponse, status_code=status.HTTP_201_CREATED)
@router.post("/", response_model=ProjectResponse, status_code=status.HTTP_201_CREATED, include_in_schema=False)
async def create_project(payload: ProjectCreate, db: Annotated[AsyncSession, Depends(get_db)], _: Annotated[WebSession, Depends(require_csrf)], actor: Annotated[User, Depends(get_current_user)]) -> ProjectResponse:
    return await project_service.create_project(db, payload.name, actor)


@router.get("", response_model=list[ProjectResponse])
@router.get("/", response_model=list[ProjectResponse], include_in_schema=False)
async def list_projects(db: Annotated[AsyncSession, Depends(get_db)], actor: Annotated[User, Depends(get_current_user)]) -> list[ProjectResponse]:
    return await project_service.get_projects(db, actor)


@router.get("/{project_id}", response_model=ProjectResponse)
async def get_project(project_id: uuid.UUID, db: Annotated[AsyncSession, Depends(get_db)], actor: Annotated[User, Depends(get_current_user)]) -> ProjectResponse:
    project = await project_service.get_project_by_id(db, project_id, actor)
    if project is None:
        raise _not_found()
    return project


@router.post("/{project_id}/end", response_model=ProjectResponse)
async def end_project(project_id: uuid.UUID, db: Annotated[AsyncSession, Depends(get_db)], _: Annotated[WebSession, Depends(require_csrf)], actor: Annotated[User, Depends(get_current_user)]) -> ProjectResponse:
    result, project = await project_service.end_project(db, project_id, actor)
    if result == "not_found":
        raise _not_found()
    if result == "forbidden":
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Insufficient permissions")
    assert project is not None
    return project


@router.get("/{project_id}/members", response_model=list[ProjectMemberResponse])
async def list_members(project_id: uuid.UUID, db: Annotated[AsyncSession, Depends(get_db)], actor: Annotated[User, Depends(get_current_user)]) -> list[ProjectMemberResponse]:
    memberships = await project_service.get_memberships(db, project_id, actor)
    if memberships is None:
        raise _not_found()
    return [ProjectMemberResponse(user_id=item.user_id, username=item.user.username, role=item.role.value, is_active=item.is_active) for item in memberships]


@router.post("/{project_id}/members", response_model=ProjectMemberResponse, status_code=status.HTTP_201_CREATED)
async def add_member(project_id: uuid.UUID, payload: ProjectMemberCreate, db: Annotated[AsyncSession, Depends(get_db)], _: Annotated[WebSession, Depends(require_csrf)], actor: Annotated[User, Depends(get_current_user)]) -> ProjectMemberResponse:
    result, membership = await project_service.add_member(
        db, project_id, payload.username, payload.role, actor
    )
    if result == "not_found":
        raise _not_found()
    if result == "forbidden":
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Insufficient permissions")
    if result == "invalid_candidate":
        raise HTTPException(status_code=status.HTTP_422_UNPROCESSABLE_CONTENT, detail="User must be an active project manager")
    if result == "duplicate":
        raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail="Project membership already active")
    assert membership is not None
    return ProjectMemberResponse(user_id=membership.user_id, username=membership.user.username, role=membership.role.value, is_active=membership.is_active)


@router.delete("/{project_id}/members/{user_id}", status_code=status.HTTP_204_NO_CONTENT)
async def remove_member(project_id: uuid.UUID, user_id: uuid.UUID, db: Annotated[AsyncSession, Depends(get_db)], _: Annotated[WebSession, Depends(require_csrf)], actor: Annotated[User, Depends(get_current_user)]) -> Response:
    result = await project_service.remove_member(db, project_id, user_id, actor)
    if result == "not_found":
        raise _not_found()
    if result == "forbidden":
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Insufficient permissions")
    return Response(status_code=status.HTTP_204_NO_CONTENT)
