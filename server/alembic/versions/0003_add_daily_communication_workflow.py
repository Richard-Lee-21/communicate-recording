"""add daily communication workflow

Revision ID: 0003_add_daily_communication_workflow
Revises: 0002_create_upload_sessions
Create Date: 2026-07-31 12:15:00.000000
"""

from __future__ import annotations

from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa

revision: str = "0003_add_daily_communication_workflow"
down_revision: Union[str, None] = "0002_create_upload_sessions"
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def upgrade() -> None:
    op.create_table(
        "daily_communication_lists",
        sa.Column("id", sa.Uuid(), nullable=False),
        sa.Column("project_id", sa.Uuid(), nullable=False),
        sa.Column("teacher_id", sa.Uuid(), nullable=False),
        sa.Column("business_date", sa.Date(), nullable=False),
        sa.Column("created_by", sa.String(length=255), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.CheckConstraint(
            "length(trim(created_by)) > 0",
            name="ck_daily_lists_created_by_not_blank",
        ),
        sa.ForeignKeyConstraint(["project_id"], ["projects.id"], ondelete="RESTRICT"),
        sa.ForeignKeyConstraint(["teacher_id"], ["teachers.id"], ondelete="RESTRICT"),
        sa.PrimaryKeyConstraint("id"),
        sa.UniqueConstraint(
            "project_id",
            "teacher_id",
            "business_date",
            name="uq_daily_lists_project_teacher_date",
        ),
    )
    op.create_index(
        op.f("ix_daily_communication_lists_project_id"),
        "daily_communication_lists",
        ["project_id"],
        unique=False,
    )
    op.create_index(
        op.f("ix_daily_communication_lists_teacher_id"),
        "daily_communication_lists",
        ["teacher_id"],
        unique=False,
    )
    op.create_index(
        op.f("ix_daily_communication_lists_business_date"),
        "daily_communication_lists",
        ["business_date"],
        unique=False,
    )

    op.create_table(
        "daily_communication_items",
        sa.Column("id", sa.Uuid(), nullable=False),
        sa.Column("daily_list_id", sa.Uuid(), nullable=False),
        sa.Column("contact_id", sa.Uuid(), nullable=False),
        sa.Column("position", sa.Integer(), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.CheckConstraint("position > 0", name="ck_daily_items_position_positive"),
        sa.ForeignKeyConstraint(
            ["daily_list_id"],
            ["daily_communication_lists.id"],
            ondelete="CASCADE",
        ),
        sa.ForeignKeyConstraint(["contact_id"], ["contacts.id"], ondelete="RESTRICT"),
        sa.PrimaryKeyConstraint("id"),
        sa.UniqueConstraint(
            "daily_list_id",
            "contact_id",
            name="uq_daily_items_list_contact",
        ),
        sa.UniqueConstraint(
            "daily_list_id",
            "position",
            name="uq_daily_items_list_position",
        ),
    )
    op.create_index(
        op.f("ix_daily_communication_items_daily_list_id"),
        "daily_communication_items",
        ["daily_list_id"],
        unique=False,
    )
    op.create_index(
        op.f("ix_daily_communication_items_contact_id"),
        "daily_communication_items",
        ["contact_id"],
        unique=False,
    )

    op.create_table(
        "communication_rounds",
        sa.Column("id", sa.Uuid(), nullable=False),
        sa.Column("daily_list_id", sa.Uuid(), nullable=False),
        sa.Column("daily_item_id", sa.Uuid(), nullable=False),
        sa.Column("project_id", sa.Uuid(), nullable=False),
        sa.Column("contact_id", sa.Uuid(), nullable=False),
        sa.Column("teacher_id", sa.Uuid(), nullable=False),
        sa.Column(
            "round_type",
            sa.Enum("PHONE", "SMS", "ONSITE", name="communicationroundtype", native_enum=False),
            nullable=False,
        ),
        sa.Column(
            "status",
            sa.Enum("ACTIVE", "COMPLETED", name="communicationroundstatus", native_enum=False),
            nullable=False,
        ),
        sa.Column("started_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("ended_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("result", sa.String(length=64), nullable=True),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.CheckConstraint(
            "ended_at IS NULL OR ended_at >= started_at",
            name="ck_communication_rounds_time_order",
        ),
        sa.CheckConstraint(
            "(status = 'ACTIVE' AND ended_at IS NULL) OR "
            "(status = 'COMPLETED' AND ended_at IS NOT NULL)",
            name="ck_communication_rounds_status_end_time",
        ),
        sa.ForeignKeyConstraint(
            ["daily_item_id"],
            ["daily_communication_items.id"],
            ondelete="RESTRICT",
        ),
        sa.ForeignKeyConstraint(
            ["daily_list_id"],
            ["daily_communication_lists.id"],
            ondelete="RESTRICT",
        ),
        sa.ForeignKeyConstraint(["project_id"], ["projects.id"], ondelete="RESTRICT"),
        sa.ForeignKeyConstraint(["contact_id"], ["contacts.id"], ondelete="RESTRICT"),
        sa.ForeignKeyConstraint(["teacher_id"], ["teachers.id"], ondelete="RESTRICT"),
        sa.PrimaryKeyConstraint("id"),
    )
    for column_name in (
        "daily_list_id",
        "daily_item_id",
        "project_id",
        "contact_id",
        "teacher_id",
    ):
        op.create_index(
            op.f(f"ix_communication_rounds_{column_name}"),
            "communication_rounds",
            [column_name],
            unique=False,
        )
    op.create_index(
        "uq_communication_rounds_active_teacher",
        "communication_rounds",
        ["teacher_id"],
        unique=True,
        sqlite_where=sa.text("status = 'ACTIVE'"),
        postgresql_where=sa.text("status = 'ACTIVE'"),
    )


def downgrade() -> None:
    op.drop_index(
        "uq_communication_rounds_active_teacher",
        table_name="communication_rounds",
    )
    for column_name in (
        "teacher_id",
        "contact_id",
        "project_id",
        "daily_item_id",
        "daily_list_id",
    ):
        op.drop_index(
            op.f(f"ix_communication_rounds_{column_name}"),
            table_name="communication_rounds",
        )
    op.drop_table("communication_rounds")
    op.drop_index(
        op.f("ix_daily_communication_items_contact_id"),
        table_name="daily_communication_items",
    )
    op.drop_index(
        op.f("ix_daily_communication_items_daily_list_id"),
        table_name="daily_communication_items",
    )
    op.drop_table("daily_communication_items")
    op.drop_index(
        op.f("ix_daily_communication_lists_business_date"),
        table_name="daily_communication_lists",
    )
    op.drop_index(
        op.f("ix_daily_communication_lists_teacher_id"),
        table_name="daily_communication_lists",
    )
    op.drop_index(
        op.f("ix_daily_communication_lists_project_id"),
        table_name="daily_communication_lists",
    )
    op.drop_table("daily_communication_lists")
