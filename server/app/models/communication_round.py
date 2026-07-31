"""Explicit communication rounds started and ended by a teacher."""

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
    Index,
    String,
    Uuid,
    text,
)
from sqlalchemy.orm import Mapped, mapped_column, relationship

from app.database import Base

if TYPE_CHECKING:
    from app.models.contact import Contact
    from app.models.daily_communication import (
        DailyCommunicationItem,
        DailyCommunicationList,
    )
    from app.models.project import Project
    from app.models.teacher import Teacher


class CommunicationRoundStatus(str, enum.Enum):
    """Lifecycle of one explicitly controlled communication round."""

    ACTIVE = "ACTIVE"
    COMPLETED = "COMPLETED"


class CommunicationRoundType(str, enum.Enum):
    """Supported communication channels."""

    PHONE = "PHONE"
    SMS = "SMS"
    ONSITE = "ONSITE"


class CommunicationRound(Base):
    """An independent evidence-bearing communication with one contact."""

    __tablename__ = "communication_rounds"
    __table_args__ = (
        CheckConstraint(
            "ended_at IS NULL OR ended_at >= started_at",
            name="ck_communication_rounds_time_order",
        ),
        CheckConstraint(
            "(status = 'ACTIVE' AND ended_at IS NULL) OR "
            "(status = 'COMPLETED' AND ended_at IS NOT NULL)",
            name="ck_communication_rounds_status_end_time",
        ),
        Index(
            "uq_communication_rounds_active_teacher",
            "teacher_id",
            unique=True,
            sqlite_where=text("status = 'ACTIVE'"),
            postgresql_where=text("status = 'ACTIVE'"),
        ),
    )

    id: Mapped[uuid.UUID] = mapped_column(
        Uuid(as_uuid=True),
        primary_key=True,
        default=uuid.uuid4,
    )
    daily_list_id: Mapped[uuid.UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("daily_communication_lists.id", ondelete="RESTRICT"),
        nullable=False,
        index=True,
    )
    daily_item_id: Mapped[uuid.UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("daily_communication_items.id", ondelete="RESTRICT"),
        nullable=False,
        index=True,
    )
    project_id: Mapped[uuid.UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("projects.id", ondelete="RESTRICT"),
        nullable=False,
        index=True,
    )
    contact_id: Mapped[uuid.UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("contacts.id", ondelete="RESTRICT"),
        nullable=False,
        index=True,
    )
    teacher_id: Mapped[uuid.UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("teachers.id", ondelete="RESTRICT"),
        nullable=False,
        index=True,
    )
    round_type: Mapped[CommunicationRoundType] = mapped_column(
        Enum(CommunicationRoundType, native_enum=False),
        nullable=False,
    )
    status: Mapped[CommunicationRoundStatus] = mapped_column(
        Enum(CommunicationRoundStatus, native_enum=False),
        nullable=False,
        default=CommunicationRoundStatus.ACTIVE,
    )
    started_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True),
        default=lambda: datetime.now(timezone.utc),
        nullable=False,
    )
    ended_at: Mapped[datetime | None] = mapped_column(
        DateTime(timezone=True),
        nullable=True,
        default=None,
    )
    result: Mapped[str | None] = mapped_column(String(64), nullable=True)
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True),
        default=lambda: datetime.now(timezone.utc),
        nullable=False,
    )

    daily_list: Mapped[DailyCommunicationList] = relationship(
        "DailyCommunicationList",
        back_populates="rounds",
    )
    daily_item: Mapped[DailyCommunicationItem] = relationship(
        "DailyCommunicationItem",
        back_populates="rounds",
    )
    project: Mapped[Project] = relationship(
        "Project",
        back_populates="communication_rounds",
    )
    contact: Mapped[Contact] = relationship(
        "Contact",
        back_populates="communication_rounds",
    )
    teacher: Mapped[Teacher] = relationship(
        "Teacher",
        back_populates="communication_rounds",
    )
