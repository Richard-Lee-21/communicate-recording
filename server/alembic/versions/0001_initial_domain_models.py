"""create initial domain model tables

Revision ID: 0001_initial_domain_models
Revises:
Create Date: 2026-07-25 22:30:00.000000

"""
from __future__ import annotations

from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa

# revision identifiers, used by Alembic.
revision: str = "0001_initial_domain_models"
down_revision: Union[str, None] = None
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def upgrade() -> None:
    op.create_table(
        "projects",
        sa.Column("id", sa.Uuid(), nullable=False),
        sa.Column("name", sa.String(length=255), nullable=False),
        sa.Column("status", sa.Enum("ACTIVE", "ENDED", name="projectstatus", native_enum=False), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("ended_at", sa.DateTime(timezone=True), nullable=True),
        sa.PrimaryKeyConstraint("id"),
    )
    op.create_table(
        "teachers",
        sa.Column("id", sa.Uuid(), nullable=False),
        sa.Column("name", sa.String(length=255), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.PrimaryKeyConstraint("id"),
    )
    op.create_table(
        "devices",
        sa.Column("id", sa.Uuid(), nullable=False),
        sa.Column("device_key", sa.String(length=128), nullable=False),
        sa.Column("name", sa.String(length=255), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.PrimaryKeyConstraint("id"),
        sa.UniqueConstraint("device_key"),
    )
    op.create_table(
        "contacts",
        sa.Column("id", sa.Uuid(), nullable=False),
        sa.Column("project_id", sa.Uuid(), nullable=False),
        sa.Column("assigned_teacher_id", sa.Uuid(), nullable=True),
        sa.Column("name", sa.String(length=255), nullable=False),
        sa.Column("phone_number", sa.String(length=64), nullable=False),
        sa.Column("queue_order", sa.Integer(), nullable=False),
        sa.Column("status", sa.Enum("ACTIVE", "SIGNED", name="contactstatus", native_enum=False), nullable=False),
        sa.Column("signed_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.ForeignKeyConstraint(["assigned_teacher_id"], ["teachers.id"], ondelete="SET NULL"),
        sa.CheckConstraint("length(trim(name)) > 0", name="ck_contacts_name_not_blank"),
        sa.CheckConstraint("length(trim(phone_number)) > 0", name="ck_contacts_phone_not_blank"),
        sa.CheckConstraint("queue_order >= 0", name="ck_contacts_queue_order_nonnegative"),
        sa.ForeignKeyConstraint(["project_id"], ["projects.id"], ondelete="RESTRICT"),
        sa.PrimaryKeyConstraint("id"),
        sa.UniqueConstraint("project_id", "phone_number", name="uq_contacts_project_phone"),
    )
    op.create_index(op.f("ix_contacts_assigned_teacher_id"), "contacts", ["assigned_teacher_id"], unique=False)
    op.create_index(op.f("ix_contacts_project_id"), "contacts", ["project_id"], unique=False)

    op.create_table(
        "teacher_bindings",
        sa.Column("id", sa.Uuid(), nullable=False),
        sa.Column("project_id", sa.Uuid(), nullable=False),
        sa.Column("teacher_id", sa.Uuid(), nullable=False),
        sa.Column("device_id", sa.Uuid(), nullable=False),
        sa.Column("started_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("ended_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.CheckConstraint(
            "ended_at IS NULL OR ended_at >= started_at",
            name="ck_teacher_bindings_time_order",
        ),
        sa.ForeignKeyConstraint(["device_id"], ["devices.id"], ondelete="RESTRICT"),
        sa.ForeignKeyConstraint(["project_id"], ["projects.id"], ondelete="RESTRICT"),
        sa.ForeignKeyConstraint(["teacher_id"], ["teachers.id"], ondelete="RESTRICT"),
        sa.PrimaryKeyConstraint("id"),
    )
    op.create_index(op.f("ix_teacher_bindings_device_id"), "teacher_bindings", ["device_id"], unique=False)
    op.create_index(op.f("ix_teacher_bindings_project_id"), "teacher_bindings", ["project_id"], unique=False)
    op.create_index(op.f("ix_teacher_bindings_teacher_id"), "teacher_bindings", ["teacher_id"], unique=False)
    op.create_index(
        "uq_teacher_bindings_active_device",
        "teacher_bindings",
        ["device_id"],
        unique=True,
        sqlite_where=sa.text("ended_at IS NULL"),
        postgresql_where=sa.text("ended_at IS NULL"),
    )
    op.create_index(
        "uq_teacher_bindings_active_teacher",
        "teacher_bindings",
        ["teacher_id"],
        unique=True,
        sqlite_where=sa.text("ended_at IS NULL"),
        postgresql_where=sa.text("ended_at IS NULL"),
    )


def downgrade() -> None:
    op.drop_index("uq_teacher_bindings_active_teacher", table_name="teacher_bindings")
    op.drop_index("uq_teacher_bindings_active_device", table_name="teacher_bindings")
    op.drop_index(op.f("ix_teacher_bindings_teacher_id"), table_name="teacher_bindings")
    op.drop_index(op.f("ix_teacher_bindings_project_id"), table_name="teacher_bindings")
    op.drop_index(op.f("ix_teacher_bindings_device_id"), table_name="teacher_bindings")
    op.drop_table("teacher_bindings")
    op.drop_index(op.f("ix_contacts_project_id"), table_name="contacts")
    op.drop_index(op.f("ix_contacts_assigned_teacher_id"), table_name="contacts")
    op.drop_table("contacts")
    op.drop_table("devices")
    op.drop_table("teachers")
    op.drop_table("projects")
