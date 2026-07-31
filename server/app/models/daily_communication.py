"""Project-manager-authored daily communication lists."""

from __future__ import annotations

from datetime import date, datetime, timezone
from typing import TYPE_CHECKING
import uuid

from sqlalchemy import (
    CheckConstraint,
    Date,
    DateTime,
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
    from app.models.contact import Contact
    from app.models.project import Project
    from app.models.teacher import Teacher


class DailyCommunicationList(Base):
    """A fixed-order list created by a project manager for one teacher and date."""

    __tablename__ = "daily_communication_lists"
    __table_args__ = (
        UniqueConstraint(
            "project_id",
            "teacher_id",
            "business_date",
            name="uq_daily_lists_project_teacher_date",
        ),
        CheckConstraint(
            "length(trim(created_by)) > 0",
            name="ck_daily_lists_created_by_not_blank",
        ),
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
    teacher_id: Mapped[uuid.UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("teachers.id", ondelete="RESTRICT"),
        nullable=False,
        index=True,
    )
    business_date: Mapped[date] = mapped_column(Date, nullable=False, index=True)
    created_by: Mapped[str] = mapped_column(String(255), nullable=False)
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True),
        default=lambda: datetime.now(timezone.utc),
        nullable=False,
    )

    project: Mapped[Project] = relationship(
        "Project",
        back_populates="daily_communication_lists",
    )
    teacher: Mapped[Teacher] = relationship(
        "Teacher",
        back_populates="daily_communication_lists",
    )
    items: Mapped[list[DailyCommunicationItem]] = relationship(
        "DailyCommunicationItem",
        back_populates="daily_list",
        cascade="all, delete-orphan",
        order_by="DailyCommunicationItem.position",
    )
    rounds: Mapped[list[CommunicationRound]] = relationship(
        "CommunicationRound",
        back_populates="daily_list",
    )


class DailyCommunicationItem(Base):
    """One contact at one immutable project-manager-defined position."""

    __tablename__ = "daily_communication_items"
    __table_args__ = (
        UniqueConstraint(
            "daily_list_id",
            "contact_id",
            name="uq_daily_items_list_contact",
        ),
        UniqueConstraint(
            "daily_list_id",
            "position",
            name="uq_daily_items_list_position",
        ),
        CheckConstraint("position > 0", name="ck_daily_items_position_positive"),
    )

    id: Mapped[uuid.UUID] = mapped_column(
        Uuid(as_uuid=True),
        primary_key=True,
        default=uuid.uuid4,
    )
    daily_list_id: Mapped[uuid.UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("daily_communication_lists.id", ondelete="CASCADE"),
        nullable=False,
        index=True,
    )
    contact_id: Mapped[uuid.UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("contacts.id", ondelete="RESTRICT"),
        nullable=False,
        index=True,
    )
    position: Mapped[int] = mapped_column(Integer, nullable=False)
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True),
        default=lambda: datetime.now(timezone.utc),
        nullable=False,
    )

    daily_list: Mapped[DailyCommunicationList] = relationship(
        "DailyCommunicationList",
        back_populates="items",
    )
    contact: Mapped[Contact] = relationship(
        "Contact",
        back_populates="daily_communication_items",
    )
    rounds: Mapped[list[CommunicationRound]] = relationship(
        "CommunicationRound",
        back_populates="daily_item",
    )
