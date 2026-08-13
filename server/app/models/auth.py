"""Web authentication users and opaque browser sessions."""

from __future__ import annotations

from datetime import datetime, timezone
import enum
import uuid
from typing import TYPE_CHECKING

from sqlalchemy import Boolean, DateTime, Enum, ForeignKey, String, Uuid
from sqlalchemy.orm import Mapped, mapped_column, relationship

from app.database import Base

if TYPE_CHECKING:
    from app.models.audit_event import AuditEvent
    from app.models.project_membership import ProjectMembership

class UserRole(str, enum.Enum):
    """Roles available to the web application."""

    SYSTEM_ADMIN = "SYSTEM_ADMIN"
    PROJECT_MANAGER = "PROJECT_MANAGER"


class User(Base):
    """A web user authenticated with an Argon2id password hash."""

    __tablename__ = "users"

    id: Mapped[uuid.UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True, default=uuid.uuid4)
    username: Mapped[str] = mapped_column(String(255), nullable=False)
    username_normalized: Mapped[str] = mapped_column(String(255), nullable=False, unique=True, index=True)
    password_hash: Mapped[str] = mapped_column(String(512), nullable=False)
    role: Mapped[UserRole] = mapped_column(Enum(UserRole, native_enum=False), nullable=False)
    is_active: Mapped[bool] = mapped_column(Boolean, nullable=False, default=True)
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=lambda: datetime.now(timezone.utc), nullable=False
    )

    web_sessions: Mapped[list[WebSession]] = relationship("WebSession", back_populates="user")
    project_memberships: Mapped[list[ProjectMembership]] = relationship("ProjectMembership", back_populates="user")
    audit_events: Mapped[list[AuditEvent]] = relationship("AuditEvent", back_populates="actor")


class WebSession(Base):
    """An opaque, revocable browser session whose token is stored hashed."""

    __tablename__ = "web_sessions"

    id: Mapped[uuid.UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True, default=uuid.uuid4)
    user_id: Mapped[uuid.UUID] = mapped_column(
        Uuid(as_uuid=True), ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True
    )
    token_hash: Mapped[str] = mapped_column(String(64), nullable=False, unique=True, index=True)
    expires_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False, index=True)
    revoked_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=lambda: datetime.now(timezone.utc), nullable=False
    )

    user: Mapped[User] = relationship("User", back_populates="web_sessions")
