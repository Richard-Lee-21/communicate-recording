"""Teacher domain model."""

from __future__ import annotations

from datetime import datetime, timezone
from typing import TYPE_CHECKING
import uuid

from sqlalchemy import DateTime, String, Uuid
from sqlalchemy.orm import Mapped, mapped_column, relationship

from app.database import Base

if TYPE_CHECKING:
    from app.models.communication_round import CommunicationRound
    from app.models.contact import Contact
    from app.models.daily_communication import DailyCommunicationList
    from app.models.teacher_binding import TeacherBinding


class Teacher(Base):
    """Teacher entity."""

    __tablename__ = "teachers"

    id: Mapped[uuid.UUID] = mapped_column(
        Uuid(as_uuid=True),
        primary_key=True,
        default=uuid.uuid4,
    )
    name: Mapped[str] = mapped_column(String(255), nullable=False, default="")
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True),
        default=lambda: datetime.now(timezone.utc),
        nullable=False,
    )

    assigned_contacts: Mapped[list[Contact]] = relationship(
        "Contact",
        back_populates="assigned_teacher",
    )
    teacher_bindings: Mapped[list[TeacherBinding]] = relationship(
        "TeacherBinding",
        back_populates="teacher",
    )
    daily_communication_lists: Mapped[list[DailyCommunicationList]] = relationship(
        "DailyCommunicationList",
        back_populates="teacher",
    )
    communication_rounds: Mapped[list[CommunicationRound]] = relationship(
        "CommunicationRound",
        back_populates="teacher",
    )
