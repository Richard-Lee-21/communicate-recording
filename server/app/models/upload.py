"""UploadSession domain model."""

from __future__ import annotations

from datetime import datetime, timezone
import enum
from typing import TYPE_CHECKING
import uuid

from sqlalchemy import (
    BigInteger,
    CheckConstraint,
    DateTime,
    Enum,
    ForeignKey,
    Index,
    String,
    UniqueConstraint,
    Uuid,
)
from sqlalchemy.orm import Mapped, mapped_column, relationship

from app.database import Base

if TYPE_CHECKING:
    from app.models.device import Device


class UploadStatus(str, enum.Enum):
    """Upload session status enumeration."""

    PENDING = "PENDING"
    COMPLETED = "COMPLETED"


class UploadSession(Base):
    """UploadSession entity for sequential chunked resumable uploads."""

    __tablename__ = "upload_sessions"
    __table_args__ = (
        UniqueConstraint(
            "device_id",
            "idempotency_key",
            name="uq_upload_sessions_device_idempotency",
        ),
        CheckConstraint(
            "total_size > 0",
            name="ck_upload_sessions_total_size_positive",
        ),
        CheckConstraint(
            "received_bytes >= 0 AND received_bytes <= total_size",
            name="ck_upload_sessions_received_bytes_range",
        ),
        CheckConstraint(
            "length(idempotency_key) = 64",
            name="ck_upload_sessions_idempotency_key_len",
        ),
        CheckConstraint(
            "length(content_sha256) = 64",
            name="ck_upload_sessions_content_sha256_len",
        ),
        Index("ix_upload_sessions_device_id", "device_id"),
        Index("ix_upload_sessions_idempotency_key", "idempotency_key"),
    )

    id: Mapped[uuid.UUID] = mapped_column(
        Uuid(as_uuid=True),
        primary_key=True,
        default=uuid.uuid4,
    )
    device_id: Mapped[uuid.UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("devices.id", ondelete="RESTRICT"),
        nullable=False,
    )
    idempotency_key: Mapped[str] = mapped_column(
        String(64),
        nullable=False,
    )
    content_sha256: Mapped[str] = mapped_column(
        String(64),
        nullable=False,
    )
    total_size: Mapped[int] = mapped_column(
        BigInteger,
        nullable=False,
    )
    received_bytes: Mapped[int] = mapped_column(
        BigInteger,
        nullable=False,
        default=0,
    )
    original_filename: Mapped[str] = mapped_column(
        String(255),
        nullable=False,
    )
    content_type: Mapped[str] = mapped_column(
        String(255),
        nullable=False,
    )
    status: Mapped[UploadStatus] = mapped_column(
        Enum(UploadStatus, native_enum=False),
        default=UploadStatus.PENDING,
        nullable=False,
    )
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True),
        default=lambda: datetime.now(timezone.utc),
        nullable=False,
    )
    updated_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True),
        default=lambda: datetime.now(timezone.utc),
        onupdate=lambda: datetime.now(timezone.utc),
        nullable=False,
    )
    completed_at: Mapped[datetime | None] = mapped_column(
        DateTime(timezone=True),
        nullable=True,
        default=None,
    )

    device: Mapped[Device] = relationship(
        "Device",
        back_populates="upload_sessions",
    )
