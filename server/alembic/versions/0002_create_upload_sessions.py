"""create upload_sessions table

Revision ID: 0002_create_upload_sessions
Revises: 0001_initial_domain_models
Create Date: 2026-07-25 23:00:00.000000

"""
from __future__ import annotations

from typing import Sequence, Union

from alembic import op
import sqlalchemy as sa

# revision identifiers, used by Alembic.
revision: str = "0002_create_upload_sessions"
down_revision: Union[str, None] = "0001_initial_domain_models"
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def upgrade() -> None:
    op.create_table(
        "upload_sessions",
        sa.Column("id", sa.Uuid(), nullable=False),
        sa.Column("device_id", sa.Uuid(), nullable=False),
        sa.Column("idempotency_key", sa.String(length=64), nullable=False),
        sa.Column("content_sha256", sa.String(length=64), nullable=False),
        sa.Column("total_size", sa.BigInteger(), nullable=False),
        sa.Column("received_bytes", sa.BigInteger(), nullable=False),
        sa.Column("original_filename", sa.String(length=255), nullable=False),
        sa.Column("content_type", sa.String(length=255), nullable=False),
        sa.Column(
            "status",
            sa.Enum("PENDING", "COMPLETED", name="uploadstatus", native_enum=False),
            nullable=False,
        ),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("completed_at", sa.DateTime(timezone=True), nullable=True),
        sa.CheckConstraint("total_size > 0", name="ck_upload_sessions_total_size_positive"),
        sa.CheckConstraint(
            "received_bytes >= 0 AND received_bytes <= total_size",
            name="ck_upload_sessions_received_bytes_range",
        ),
        sa.CheckConstraint(
            "length(idempotency_key) = 64",
            name="ck_upload_sessions_idempotency_key_len",
        ),
        sa.CheckConstraint(
            "length(content_sha256) = 64",
            name="ck_upload_sessions_content_sha256_len",
        ),
        sa.ForeignKeyConstraint(["device_id"], ["devices.id"], ondelete="RESTRICT"),
        sa.PrimaryKeyConstraint("id"),
        sa.UniqueConstraint("device_id", "idempotency_key", name="uq_upload_sessions_device_idempotency"),
    )
    op.create_index(
        op.f("ix_upload_sessions_device_id"),
        "upload_sessions",
        ["device_id"],
        unique=False,
    )
    op.create_index(
        op.f("ix_upload_sessions_idempotency_key"),
        "upload_sessions",
        ["idempotency_key"],
        unique=False,
    )


def downgrade() -> None:
    op.drop_index(op.f("ix_upload_sessions_idempotency_key"), table_name="upload_sessions")
    op.drop_index(op.f("ix_upload_sessions_device_id"), table_name="upload_sessions")
    op.drop_table("upload_sessions")
