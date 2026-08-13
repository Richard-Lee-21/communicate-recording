"""Pydantic v2 schemas for Project entity."""

from __future__ import annotations

from datetime import datetime
import uuid

from pydantic import BaseModel, ConfigDict, field_validator

from app.models.project import ProjectStatus


class ProjectCreate(BaseModel):
    """Schema for creating a project."""

    name: str

    @field_validator("name")
    @classmethod
    def validate_name(cls, v: str) -> str:
        """Trim name and ensure it is nonblank and within length limits."""
        if not isinstance(v, str):
            raise ValueError("Project name must be a string")
        trimmed = v.strip()
        if not trimmed:
            raise ValueError("Project name must not be blank")
        if len(trimmed) > 255:
            raise ValueError("Project name must not exceed 255 characters")
        return trimmed


class ProjectResponse(BaseModel):
    """Schema for returning project data."""

    id: uuid.UUID
    name: str
    status: ProjectStatus
    created_at: datetime
    ended_at: datetime | None = None

    model_config = ConfigDict(from_attributes=True)


class ProjectMemberCreate(BaseModel):
    username: str

    @field_validator("username")
    @classmethod
    def validate_username(cls, value: str) -> str:
        value = value.strip()
        if not value:
            raise ValueError("Username must not be blank")
        return value


class ProjectMemberResponse(BaseModel):
    user_id: uuid.UUID
    username: str
    role: str
    is_active: bool

    model_config = ConfigDict(from_attributes=True)
