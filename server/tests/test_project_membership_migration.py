"""Staged owner-membership rollout for databases with existing projects."""

from __future__ import annotations

from datetime import datetime, timezone
from pathlib import Path
import uuid

from alembic import command
from alembic.config import Config
import pytest
import sqlalchemy as sa

from app.config import get_settings


def migration_config() -> Config:
    return Config(str(Path(__file__).parents[1] / "alembic.ini"))


def insert_project(connection: sa.Connection, project_id: uuid.UUID) -> None:
    connection.execute(
        sa.text(
            "INSERT INTO projects (id, name, status, created_at, ended_at) "
            "VALUES (:id, 'Existing', 'ACTIVE', :created_at, NULL)"
        ),
        {
            "id": project_id.hex,
            "created_at": datetime(2026, 1, 1, tzinfo=timezone.utc).isoformat(),
        },
    )


def insert_user(
    connection: sa.Connection,
    user_id: uuid.UUID,
    *,
    username: str,
    role: str,
    created_at: datetime,
    active: bool = True,
) -> None:
    connection.execute(
        sa.text(
            "INSERT INTO users "
            "(id, username, username_normalized, password_hash, role, is_active, created_at) "
            "VALUES (:id, :username, :username, 'env-created-hash', :role, :active, :created_at)"
        ),
        {
            "id": user_id.hex,
            "username": username,
            "role": role,
            "active": active,
            "created_at": created_at.isoformat(),
        },
    )


def configure_database(monkeypatch: pytest.MonkeyPatch, database: Path) -> sa.Engine:
    monkeypatch.setenv("DATABASE_URL", f"sqlite+aiosqlite:///{database.as_posix()}")
    get_settings.cache_clear()
    return sa.create_engine(f"sqlite:///{database.as_posix()}")


def test_0005_backfills_existing_projects_to_earliest_active_admin(
    monkeypatch: pytest.MonkeyPatch, tmp_path: Path
) -> None:
    database = tmp_path / "existing.db"
    engine = configure_database(monkeypatch, database)
    try:
        command.upgrade(migration_config(), "0004_web_authentication")
        project_id, manager_id, admin_id = uuid.uuid4(), uuid.uuid4(), uuid.uuid4()
        with engine.begin() as connection:
            insert_project(connection, project_id)
            insert_user(
                connection,
                manager_id,
                username="earlier-manager",
                role="PROJECT_MANAGER",
                created_at=datetime(2025, 1, 1, tzinfo=timezone.utc),
            )
            insert_user(
                connection,
                admin_id,
                username="admin",
                role="SYSTEM_ADMIN",
                created_at=datetime(2026, 1, 1, tzinfo=timezone.utc),
            )

        command.upgrade(migration_config(), "head")

        with engine.connect() as connection:
            membership = connection.execute(
                sa.text(
                    "SELECT project_id, user_id, role, is_active "
                    "FROM project_memberships WHERE project_id = :project_id"
                ),
                {"project_id": project_id.hex},
            ).mappings().one()
        assert membership == {
            "project_id": project_id.hex,
            "user_id": admin_id.hex,
            "role": "OWNER",
            "is_active": 1,
        }
    finally:
        engine.dispose()
        get_settings.cache_clear()


def test_0005_stops_before_creating_ownerless_memberships(
    monkeypatch: pytest.MonkeyPatch, tmp_path: Path
) -> None:
    database = tmp_path / "ownerless.db"
    engine = configure_database(monkeypatch, database)
    try:
        command.upgrade(migration_config(), "0004_web_authentication")
        with engine.begin() as connection:
            insert_project(connection, uuid.uuid4())

        with pytest.raises(
            RuntimeError,
            match=(
                "upgrade to 0004.*create an initial user securely via the env-only CLI.*upgrade head"
            ),
        ):
            command.upgrade(migration_config(), "head")

        with engine.begin() as connection:
            insert_user(
                connection,
                uuid.uuid4(),
                username="initial-admin",
                role="SYSTEM_ADMIN",
                created_at=datetime(2026, 1, 1, tzinfo=timezone.utc),
            )
        command.upgrade(migration_config(), "head")
        with engine.connect() as connection:
            assert connection.execute(sa.text("SELECT count(*) FROM project_memberships")).scalar_one() == 1
    finally:
        engine.dispose()
        get_settings.cache_clear()
