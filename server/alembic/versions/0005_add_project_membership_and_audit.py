"""add project membership and audit

Revision ID: 0005_project_membership_audit
Revises: 0004_web_authentication
Create Date: 2026-08-13 13:00:00.000000
"""

from __future__ import annotations

from typing import Sequence, Union
from datetime import datetime, timezone
import uuid

from alembic import op
import sqlalchemy as sa

revision: str = "0005_project_membership_audit"
down_revision: Union[str, None] = "0004_web_authentication"
branch_labels: Union[str, Sequence[str], None] = None
depends_on: Union[str, Sequence[str], None] = None


def upgrade() -> None:
    connection = op.get_bind()
    projects = sa.table("projects", sa.column("id", sa.Uuid()))
    users = sa.table(
        "users",
        sa.column("id", sa.Uuid()),
        sa.column("role", sa.String()),
        sa.column("is_active", sa.Boolean()),
        sa.column("created_at", sa.DateTime(timezone=True)),
    )
    project_ids = list(connection.execute(sa.select(projects.c.id)).scalars())
    owner_user_id = None
    if project_ids:
        owner_user_id = connection.execute(
            sa.select(users.c.id)
            .where(users.c.is_active.is_(True), users.c.role == "SYSTEM_ADMIN")
            .order_by(users.c.created_at.asc(), users.c.id.asc())
            .limit(1)
        ).scalar_one_or_none()
        if owner_user_id is None:
            owner_user_id = connection.execute(
                sa.select(users.c.id)
                .where(users.c.is_active.is_(True), users.c.role == "PROJECT_MANAGER")
                .order_by(users.c.created_at.asc(), users.c.id.asc())
                .limit(1)
            ).scalar_one_or_none()
        if owner_user_id is None:
            raise RuntimeError(
                "Existing projects require an OWNER: upgrade to 0004, create an initial "
                "user securely via the env-only CLI, then upgrade head."
            )

    op.create_table(
        "project_memberships",
        sa.Column("id", sa.Uuid(), nullable=False),
        sa.Column("project_id", sa.Uuid(), nullable=False),
        sa.Column("user_id", sa.Uuid(), nullable=False),
        sa.Column("role", sa.Enum("OWNER", "MANAGER", name="projectmembershiprole", native_enum=False), nullable=False),
        sa.Column("is_active", sa.Boolean(), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("deactivated_at", sa.DateTime(timezone=True), nullable=True),
        sa.ForeignKeyConstraint(["project_id"], ["projects.id"], ondelete="RESTRICT"),
        sa.ForeignKeyConstraint(["user_id"], ["users.id"], ondelete="RESTRICT"),
        sa.PrimaryKeyConstraint("id"),
        sa.UniqueConstraint("project_id", "user_id", name="uq_project_memberships_project_user"),
    )
    op.create_index("ix_project_memberships_project_active", "project_memberships", ["project_id", "is_active"], unique=False)
    op.create_index("ix_project_memberships_user_active", "project_memberships", ["user_id", "is_active"], unique=False)

    memberships = sa.table(
        "project_memberships",
        sa.column("id", sa.Uuid()),
        sa.column("project_id", sa.Uuid()),
        sa.column("user_id", sa.Uuid()),
        sa.column("role", sa.String()),
        sa.column("is_active", sa.Boolean()),
        sa.column("created_at", sa.DateTime(timezone=True)),
        sa.column("deactivated_at", sa.DateTime(timezone=True)),
    )
    if project_ids:
        assert owner_user_id is not None
        created_at = datetime.now(timezone.utc)
        connection.execute(
            memberships.insert(),
            [
                {
                    "id": uuid.uuid4(),
                    "project_id": project_id,
                    "user_id": owner_user_id,
                    "role": "OWNER",
                    "is_active": True,
                    "created_at": created_at,
                    "deactivated_at": None,
                }
                for project_id in project_ids
            ],
        )

    op.create_table(
        "audit_events",
        sa.Column("id", sa.Uuid(), nullable=False),
        sa.Column("project_id", sa.Uuid(), nullable=False),
        sa.Column("actor_user_id", sa.Uuid(), nullable=False),
        sa.Column("action", sa.String(length=64), nullable=False),
        sa.Column("target_type", sa.String(length=64), nullable=False),
        sa.Column("target_id", sa.Uuid(), nullable=False),
        sa.Column("occurred_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("details_json", sa.JSON(), nullable=False),
        sa.ForeignKeyConstraint(["project_id"], ["projects.id"], ondelete="RESTRICT"),
        sa.ForeignKeyConstraint(["actor_user_id"], ["users.id"], ondelete="RESTRICT"),
        sa.PrimaryKeyConstraint("id"),
    )
    op.create_index(op.f("ix_audit_events_project_id"), "audit_events", ["project_id"], unique=False)
    op.create_index(op.f("ix_audit_events_actor_user_id"), "audit_events", ["actor_user_id"], unique=False)
    op.create_index(op.f("ix_audit_events_occurred_at"), "audit_events", ["occurred_at"], unique=False)


def downgrade() -> None:
    op.drop_index(op.f("ix_audit_events_occurred_at"), table_name="audit_events")
    op.drop_index(op.f("ix_audit_events_actor_user_id"), table_name="audit_events")
    op.drop_index(op.f("ix_audit_events_project_id"), table_name="audit_events")
    op.drop_table("audit_events")
    op.drop_index("ix_project_memberships_user_active", table_name="project_memberships")
    op.drop_index("ix_project_memberships_project_active", table_name="project_memberships")
    op.drop_table("project_memberships")
