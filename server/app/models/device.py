"""Device domain model."""

from __future__ import annotations

from datetime import datetime, timezone
from typing import TYPE_CHECKING
import uuid

from sqlalchemy import DateTime, String, Uuid
from sqlalchemy.orm import Mapped, mapped_column, relationship

from app.database import Base

if TYPE_CHECKING:
    from app.models.teacher_binding import TeacherBinding
    from app.models.upload import UploadSession


class Device(Base):
    """Device entity."""

    __tablename__ = "devices"

    id: Mapped[uuid.UUID] = mapped_column(
        Uuid(as_uuid=True),
        primary_key=True,
        default=uuid.uuid4,
    )
    device_key: Mapped[str] = mapped_column(
        String(128),
        nullable=False,
        unique=True,
    )
    name: Mapped[str] = mapped_column(String(255), nullable=False, default="")
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True),
        default=lambda: datetime.now(timezone.utc),
        nullable=False,
    )

    teacher_bindings: Mapped[list[TeacherBinding]] = relationship(
        "TeacherBinding",
        back_populates="device",
    )
    upload_sessions: Mapped[list[UploadSession]] = relationship(
        "UploadSession",
        back_populates="device",
    )
