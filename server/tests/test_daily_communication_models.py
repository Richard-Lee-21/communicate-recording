"""Tests for daily communication list and communication round models."""

from datetime import date, datetime, timezone

import pytest
from alembic.config import Config
from alembic.script import ScriptDirectory
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

import app.models  # noqa: F401
from app.database import Base, build_engine
from app.models import (
    CommunicationRound,
    CommunicationRoundStatus,
    CommunicationRoundType,
    Contact,
    DailyCommunicationItem,
    DailyCommunicationList,
    Project,
    Teacher,
)


def test_daily_communication_tables_are_registered() -> None:
    """All new workflow tables must be registered in SQLAlchemy metadata."""
    assert {
        "daily_communication_lists",
        "daily_communication_items",
        "communication_rounds",
    }.issubset(Base.metadata.tables)


def test_alembic_revision_ids_fit_default_version_column() -> None:
    """Every revision ID must fit Alembic's default 32-character column."""
    scripts = ScriptDirectory.from_config(Config("alembic.ini"))
    assert all(len(revision.revision) <= 32 for revision in scripts.walk_revisions())


@pytest.mark.asyncio
async def test_daily_list_rejects_duplicate_contact_and_position() -> None:
    """One daily list cannot duplicate either a contact or a display position."""
    engine = build_engine("sqlite+aiosqlite:///:memory:")
    try:
        async with engine.begin() as connection:
            await connection.run_sync(Base.metadata.create_all)

        session_factory = async_sessionmaker(
            engine,
            class_=AsyncSession,
            expire_on_commit=False,
        )
        async with session_factory() as session:
            project = Project(name="Project")
            teacher = Teacher(name="Teacher")
            session.add_all([project, teacher])
            await session.flush()

            contact_a = Contact(
                project_id=project.id,
                name="A",
                phone_number="13800138000",
                queue_order=0,
            )
            contact_b = Contact(
                project_id=project.id,
                name="B",
                phone_number="13800138001",
                queue_order=1,
            )
            session.add_all([contact_a, contact_b])
            await session.flush()

            daily_list = DailyCommunicationList(
                project_id=project.id,
                teacher_id=teacher.id,
                business_date=date(2026, 7, 31),
                created_by="项目经理王",
            )
            session.add(daily_list)
            await session.flush()

            session.add(
                DailyCommunicationItem(
                    daily_list_id=daily_list.id,
                    contact_id=contact_a.id,
                    position=1,
                )
            )
            await session.commit()
            daily_list_id = daily_list.id
            contact_a_id = contact_a.id
            contact_b_id = contact_b.id

            session.add(
                DailyCommunicationItem(
                    daily_list_id=daily_list_id,
                    contact_id=contact_a_id,
                    position=2,
                )
            )
            with pytest.raises(IntegrityError):
                await session.commit()
            await session.rollback()

            session.add(
                DailyCommunicationItem(
                    daily_list_id=daily_list_id,
                    contact_id=contact_b_id,
                    position=1,
                )
            )
            with pytest.raises(IntegrityError):
                await session.commit()
    finally:
        await engine.dispose()


@pytest.mark.asyncio
async def test_only_one_active_round_per_teacher() -> None:
    """A teacher can have at most one active communication round."""
    engine = build_engine("sqlite+aiosqlite:///:memory:")
    try:
        async with engine.begin() as connection:
            await connection.run_sync(Base.metadata.create_all)

        session_factory = async_sessionmaker(
            engine,
            class_=AsyncSession,
            expire_on_commit=False,
        )
        async with session_factory() as session:
            project = Project(name="Project")
            teacher = Teacher(name="Teacher")
            session.add_all([project, teacher])
            await session.flush()

            contacts = [
                Contact(
                    project_id=project.id,
                    name=name,
                    phone_number=phone,
                    queue_order=position,
                )
                for position, (name, phone) in enumerate(
                    [("A", "13800138000"), ("B", "13800138001")],
                    start=1,
                )
            ]
            session.add_all(contacts)
            await session.flush()

            daily_list = DailyCommunicationList(
                project_id=project.id,
                teacher_id=teacher.id,
                business_date=date(2026, 7, 31),
                created_by="项目经理王",
            )
            session.add(daily_list)
            await session.flush()

            items = [
                DailyCommunicationItem(
                    daily_list_id=daily_list.id,
                    contact_id=contact.id,
                    position=position,
                )
                for position, contact in enumerate(contacts, start=1)
            ]
            session.add_all(items)
            await session.flush()

            first_round = CommunicationRound(
                daily_list_id=daily_list.id,
                daily_item_id=items[0].id,
                project_id=project.id,
                contact_id=contacts[0].id,
                teacher_id=teacher.id,
                round_type=CommunicationRoundType.ONSITE,
                status=CommunicationRoundStatus.ACTIVE,
            )
            session.add(first_round)
            await session.commit()
            daily_list_id = daily_list.id
            project_id = project.id
            teacher_id = teacher.id
            item_ids = [item.id for item in items]
            contact_ids = [contact.id for contact in contacts]
            first_round_id = first_round.id

            session.add(
                CommunicationRound(
                    daily_list_id=daily_list_id,
                    daily_item_id=item_ids[1],
                    project_id=project_id,
                    contact_id=contact_ids[1],
                    teacher_id=teacher_id,
                    round_type=CommunicationRoundType.ONSITE,
                    status=CommunicationRoundStatus.ACTIVE,
                )
            )
            with pytest.raises(IntegrityError):
                await session.commit()
            await session.rollback()

            first_round = await session.get(CommunicationRound, first_round_id)
            assert first_round is not None
            first_round.status = CommunicationRoundStatus.COMPLETED
            first_round.ended_at = datetime.now(timezone.utc)
            session.add(first_round)
            await session.commit()

            session.add(
                CommunicationRound(
                    daily_list_id=daily_list_id,
                    daily_item_id=item_ids[1],
                    project_id=project_id,
                    contact_id=contact_ids[1],
                    teacher_id=teacher_id,
                    round_type=CommunicationRoundType.ONSITE,
                    status=CommunicationRoundStatus.ACTIVE,
                )
            )
            await session.commit()
    finally:
        await engine.dispose()
