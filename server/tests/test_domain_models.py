"""Tests for SQLAlchemy 2 domain models and constraints."""

from datetime import datetime, timezone
import uuid

import pytest
from sqlalchemy import select, text
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker
from sqlalchemy.orm import selectinload

import app.models  # noqa: F401
from app.database import Base, build_engine
from app.models import Contact, ContactStatus, Device, Project, ProjectStatus, Teacher, TeacherBinding


@pytest.mark.asyncio
async def test_metadata_registration() -> None:
    """Verify app.models registers all domain tables in Base.metadata."""
    table_names = set(Base.metadata.tables.keys())
    expected_tables = {"projects", "teachers", "devices", "contacts", "teacher_bindings"}
    assert expected_tables.issubset(table_names)


@pytest.mark.asyncio
async def test_sqlite_engine_enforces_foreign_keys() -> None:
    """Every SQLite connection must reject rows that reference missing parents."""
    engine = build_engine("sqlite+aiosqlite:///:memory:")
    try:
        async with engine.connect() as connection:
            enabled = await connection.scalar(text("PRAGMA foreign_keys"))
        assert enabled == 1

        async with engine.begin() as connection:
            await connection.run_sync(Base.metadata.create_all)

        session_factory = async_sessionmaker(engine, class_=AsyncSession, expire_on_commit=False)
        async with session_factory() as session:
            session.add(
                Contact(
                    project_id=uuid.uuid4(),
                    name="Orphan contact",
                    phone_number="13800138001",
                    queue_order=0,
                    status=ContactStatus.ACTIVE,
                )
            )
            with pytest.raises(IntegrityError):
                await session.commit()
            await session.rollback()
    finally:
        await engine.dispose()


@pytest.mark.asyncio
async def test_contact_phone_uniqueness_within_project_and_allowance_across_projects() -> None:
    """Verify phone uniqueness within a project and allowance across different projects using temporary SQLite."""
    engine = build_engine("sqlite+aiosqlite:///:memory:")
    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)

    session_factory = async_sessionmaker(engine, class_=AsyncSession, expire_on_commit=False)

    async with session_factory() as session:
        project_1 = Project(name="Project Alpha")
        project_2 = Project(name="Project Beta")
        session.add_all([project_1, project_2])
        await session.commit()

        # Add initial contact to project 1
        contact_p1 = Contact(
            project_id=project_1.id,
            name="张三",
            phone_number="13800138000",
            queue_order=1,
            status=ContactStatus.ACTIVE,
        )
        session.add(contact_p1)
        await session.commit()

        # Adding same phone number to project 2 should succeed
        contact_p2 = Contact(
            project_id=project_2.id,
            name="另一个张三",
            phone_number="13800138000",
            queue_order=1,
            status=ContactStatus.ACTIVE,
        )
        session.add(contact_p2)
        await session.commit()

        # Adding duplicate phone number within project 1 should fail
        duplicate_contact_p1 = Contact(
            project_id=project_1.id,
            name="重复联系人",
            phone_number="13800138000",
            queue_order=2,
            status=ContactStatus.ACTIVE,
        )
        session.add(duplicate_contact_p1)
        with pytest.raises(IntegrityError):
            await session.commit()
        await session.rollback()

    await engine.dispose()


@pytest.mark.asyncio
async def test_domain_model_creation_defaults_and_relationships() -> None:
    """Verify UUID generation, UTC timestamps, statuses, and relationships."""
    engine = build_engine("sqlite+aiosqlite:///:memory:")
    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)

    session_factory = async_sessionmaker(engine, class_=AsyncSession, expire_on_commit=False)

    async with session_factory() as session:
        project = Project(name="Campaign A", status=ProjectStatus.ACTIVE)
        teacher = Teacher(name="Alice")
        device = Device(device_key="oppo-a1i-demo-001", name="Handset 01")

        session.add_all([project, teacher, device])
        await session.commit()

        # Verify UUID primary key auto-generation and UTC timestamps
        assert isinstance(project.id, uuid.UUID)
        assert isinstance(teacher.id, uuid.UUID)
        assert isinstance(device.id, uuid.UUID)
        assert project.created_at.tzinfo == timezone.utc
        assert teacher.created_at.tzinfo == timezone.utc

        # Create contact with relationship
        contact = Contact(
            project_id=project.id,
            assigned_teacher_id=teacher.id,
            name="李四",
            phone_number="13900139000",
            queue_order=10,
            status=ContactStatus.ACTIVE,
        )
        session.add(contact)
        await session.commit()

        assert contact.status == ContactStatus.ACTIVE
        assert contact.signed_at is None

        # Update contact to SIGNED
        now_utc = datetime.now(timezone.utc)
        contact.status = ContactStatus.SIGNED
        contact.signed_at = now_utc
        await session.commit()

        # Create TeacherBinding recording historical association
        binding = TeacherBinding(
            project_id=project.id,
            teacher_id=teacher.id,
            device_id=device.id,
        )
        session.add(binding)
        await session.commit()

        assert binding.started_at.tzinfo == timezone.utc
        assert binding.ended_at is None

        # Query project with relationships
        res = await session.execute(
            select(Project)
            .options(
                selectinload(Project.contacts),
                selectinload(Project.teacher_bindings),
            )
            .where(Project.id == project.id)
        )
        queried_project = res.scalar_one()

        assert queried_project.status == ProjectStatus.ACTIVE
        assert len(queried_project.contacts) == 1
        assert queried_project.contacts[0].phone_number == "13900139000"
        assert queried_project.contacts[0].status == ContactStatus.SIGNED
        assert len(queried_project.teacher_bindings) == 1
        assert queried_project.teacher_bindings[0].teacher_id == teacher.id

    await engine.dispose()


@pytest.mark.asyncio
async def test_only_one_active_binding_per_teacher_and_device() -> None:
    engine = build_engine("sqlite+aiosqlite:///:memory:")
    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)

    session_factory = async_sessionmaker(engine, class_=AsyncSession, expire_on_commit=False)

    async with session_factory() as session:
        project = Project(name="Campaign")
        teacher_1 = Teacher(name="Alice")
        teacher_2 = Teacher(name="Bob")
        device_1 = Device(device_key="device-1", name="Phone 1")
        device_2 = Device(device_key="device-2", name="Phone 2")
        session.add_all([project, teacher_1, teacher_2, device_1, device_2])
        await session.commit()
        project_id = project.id
        teacher_1_id = teacher_1.id
        teacher_2_id = teacher_2.id
        device_1_id = device_1.id
        device_2_id = device_2.id

        session.add(
            TeacherBinding(
                project_id=project_id,
                teacher_id=teacher_1_id,
                device_id=device_1_id,
            )
        )
        await session.commit()

        session.add(
            TeacherBinding(
                project_id=project_id,
                teacher_id=teacher_2_id,
                device_id=device_1_id,
            )
        )
        with pytest.raises(IntegrityError):
            await session.commit()
        await session.rollback()

        session.add(
            TeacherBinding(
                project_id=project_id,
                teacher_id=teacher_1_id,
                device_id=device_2_id,
            )
        )
        with pytest.raises(IntegrityError):
            await session.commit()
        await session.rollback()

    await engine.dispose()
