"""Contact domain model."""

from __future__ import annotations

from datetime import datetime, timezone
import enum
from typing import TYPE_CHECKING
import uuid

from sqlalchemy import (
    CheckConstraint,
    DateTime,
    Enum,
    ForeignKey,
    Integer,
    String,
    UniqueConstraint,
    Uuid,
)
from sqlalchemy.orm import Mapped, mapped_column, relationship

from app.database import Base

if TYPE_CHECKING:
    from app.models.communication_round import CommunicationRound
    from app.models.daily_communication import DailyCommunicationItem
    from app.models.project import Project
    from app.models.teacher import Teacher


class ContactStatus(str, enum.Enum):
    """Contact status enumeration."""

    ACTIVE = "ACTIVE"
    SIGNED = "SIGNED"


class Contact(Base):
    """Contact entity within a project."""

    __tablename__ = "contacts"
    __table_args__ = (
        UniqueConstraint("project_id", "phone_number", name="uq_contacts_project_phone"),
        CheckConstraint("length(trim(name)) > 0", name="ck_contacts_name_not_blank"),
        CheckConstraint(
            "length(trim(phone_number)) > 0",
            name="ck_contacts_phone_not_blank",
        ),
        CheckConstraint("queue_order >= 0", name="ck_contacts_queue_order_nonnegative"),
    )

    id: Mapped[uuid.UUID] = mapped_column(
        Uuid(as_uuid=True),
        primary_key=True,
        default=uuid.uuid4,
    )
    project_id: Mapped[uuid.UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("projects.id", ondelete="RESTRICT"),
        nullable=False,
        index=True,
    )
    assigned_teacher_id: Mapped[uuid.UUID | None] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("teachers.id", ondelete="SET NULL"),
        nullable=True,
        index=True,
    )
    name: Mapped[str] = mapped_column(
        String(255),
        nullable=False,
    )
    phone_number: Mapped[str] = mapped_column(
        String(64),
        nullable=False,
    )
    queue_order: Mapped[int] = mapped_column(
        Integer,
        nullable=False,
        default=0,
    )
    status: Mapped[ContactStatus] = mapped_column(
        Enum(ContactStatus, native_enum=False),
        default=ContactStatus.ACTIVE,
        nullable=False,
    )
    signed_at: Mapped[datetime | None] = mapped_column(
        DateTime(timezone=True),
        nullable=True,
        default=None,
    )
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True),
        default=lambda: datetime.now(timezone.utc),
        nullable=False,
    )

    project: Mapped[Project] = relationship(
        "Project",
        back_populates="contacts",
    )
    assigned_teacher: Mapped[Teacher | None] = relationship(
        "Teacher",
        back_populates="assigned_contacts",
    )
    daily_communication_items: Mapped[list[DailyCommunicationItem]] = relationship(
        "DailyCommunicationItem",
        back_populates="contact",
    )
    communication_rounds: Mapped[list[CommunicationRound]] = relationship(
        "CommunicationRound",
        back_populates="contact",
    )
