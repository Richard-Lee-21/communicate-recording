"""Project domain model."""

from __future__ import annotations

from datetime import datetime, timezone
import enum
from typing import TYPE_CHECKING
import uuid

from sqlalchemy import DateTime, Enum, String, Uuid
from sqlalchemy.orm import Mapped, mapped_column, relationship

from app.database import Base

if TYPE_CHECKING:
    from app.models.audit_event import AuditEvent
    from app.models.communication_round import CommunicationRound
    from app.models.contact import Contact
    from app.models.daily_communication import DailyCommunicationList
    from app.models.teacher_binding import TeacherBinding
    from app.models.project_membership import ProjectMembership


class ProjectStatus(str, enum.Enum):
    """Project status enumeration."""

    ACTIVE = "ACTIVE"
    ENDED = "ENDED"


class Project(Base):
    """Project entity representing a recording campaign or project."""

    __tablename__ = "projects"

    id: Mapped[uuid.UUID] = mapped_column(
        Uuid(as_uuid=True),
        primary_key=True,
        default=uuid.uuid4,
    )
    name: Mapped[str] = mapped_column(String(255), nullable=False, default="")
    status: Mapped[ProjectStatus] = mapped_column(
        Enum(ProjectStatus, native_enum=False),
        default=ProjectStatus.ACTIVE,
        nullable=False,
    )
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True),
        default=lambda: datetime.now(timezone.utc),
        nullable=False,
    )
    ended_at: Mapped[datetime | None] = mapped_column(
        DateTime(timezone=True),
        nullable=True,
        default=None,
    )

    contacts: Mapped[list[Contact]] = relationship(
        "Contact",
        back_populates="project",
    )
    teacher_bindings: Mapped[list[TeacherBinding]] = relationship(
        "TeacherBinding",
        back_populates="project",
    )
    daily_communication_lists: Mapped[list[DailyCommunicationList]] = relationship(
        "DailyCommunicationList",
        back_populates="project",
    )
    communication_rounds: Mapped[list[CommunicationRound]] = relationship(
        "CommunicationRound",
        back_populates="project",
    )
    memberships: Mapped[list[ProjectMembership]] = relationship("ProjectMembership", back_populates="project")
    audit_events: Mapped[list[AuditEvent]] = relationship("AuditEvent", back_populates="project")
