"""Schemas for ordered daily communication lists."""

from __future__ import annotations

from datetime import date, datetime
import enum
import uuid

from pydantic import BaseModel, ConfigDict, field_validator

from app.models.communication_round import (
    CommunicationRoundStatus,
    CommunicationRoundType,
)


class DailyCommunicationItemStatus(str, enum.Enum):
    """Display status derived from communication rounds."""

    PENDING = "PENDING"
    ACTIVE = "ACTIVE"
    COMMUNICATED = "COMMUNICATED"


class DailyCommunicationListCreate(BaseModel):
    """Project-manager input for one teacher's ordered daily list."""

    teacher_id: uuid.UUID
    business_date: date
    created_by: str
    contact_ids: list[uuid.UUID]

    @field_validator("created_by")
    @classmethod
    def validate_created_by(cls, value: str) -> str:
        trimmed = value.strip()
        if not trimmed:
            raise ValueError("created_by must not be blank")
        if len(trimmed) > 255:
            raise ValueError("created_by must not exceed 255 characters")
        return trimmed

    @field_validator("contact_ids")
    @classmethod
    def validate_contact_ids(cls, value: list[uuid.UUID]) -> list[uuid.UUID]:
        if not value:
            raise ValueError("contact_ids must not be empty")
        if len(set(value)) != len(value):
            raise ValueError("contact_ids must not contain duplicates")
        return value


class DailyContactResponse(BaseModel):
    """Contact fields needed by the teacher's ordered list."""

    id: uuid.UUID
    name: str
    phone_number: str

    model_config = ConfigDict(from_attributes=True)


class DailyCommunicationItemResponse(BaseModel):
    """One ordered list item with round-derived presentation state."""

    id: uuid.UUID
    position: int
    contact: DailyContactResponse
    status: DailyCommunicationItemStatus
    completed_round_count: int
    active_round_id: uuid.UUID | None = None


class DailyCommunicationListResponse(BaseModel):
    """One complete daily list in immutable project-manager order."""

    id: uuid.UUID
    project_id: uuid.UUID
    teacher_id: uuid.UUID
    business_date: date
    created_by: str
    created_at: datetime
    items: list[DailyCommunicationItemResponse]
    communicated_contact_count: int
    completed_round_count: int


class CommunicationRoundStart(BaseModel):
    """Teacher-selected channel for a new communication round."""

    round_type: CommunicationRoundType


class CommunicationRoundEnd(BaseModel):
    """Teacher-confirmed result for the round being ended."""

    result: str | None = None

    @field_validator("result")
    @classmethod
    def validate_result(cls, value: str | None) -> str | None:
        if value is None:
            return None
        trimmed = value.strip()
        if not trimmed:
            raise ValueError("result must not be blank")
        if len(trimmed) > 64:
            raise ValueError("result must not exceed 64 characters")
        return trimmed


class CommunicationRoundResponse(BaseModel):
    """One explicitly started and ended communication round."""

    id: uuid.UUID
    daily_list_id: uuid.UUID
    daily_item_id: uuid.UUID
    project_id: uuid.UUID
    contact_id: uuid.UUID
    teacher_id: uuid.UUID
    round_type: CommunicationRoundType
    status: CommunicationRoundStatus
    started_at: datetime
    ended_at: datetime | None = None
    result: str | None = None
