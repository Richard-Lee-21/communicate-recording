"""Tests for the secure initial web-user creation CLI."""

from __future__ import annotations

import asyncio
import secrets

import pytest
from sqlalchemy import select
from sqlalchemy.ext.asyncio import async_sessionmaker, create_async_engine

from app.database import Base
from app.models.auth import User


def test_create_user_cli_creates_active_user_without_printing_secret(
    monkeypatch: pytest.MonkeyPatch,
    capsys: pytest.CaptureFixture[str],
    tmp_path,
) -> None:
    """The CLI reads its initial password only from the environment and is quiet about it."""
    database_url = f"sqlite+aiosqlite:///{tmp_path / 'users.db'}"
    password = secrets.token_urlsafe(24)
    monkeypatch.setenv("DATABASE_URL", database_url)
    monkeypatch.setenv("CR_INITIAL_PASSWORD", password)

    async def create_tables() -> None:
        engine = create_async_engine(database_url)
        async with engine.begin() as connection:
            await connection.run_sync(Base.metadata.create_all)
        await engine.dispose()

    asyncio.run(create_tables())

    from app.cli.create_user import main

    assert main(["--username", "manager.test", "--role", "PROJECT_MANAGER"]) == 0

    async def get_user() -> User:
        engine = create_async_engine(database_url)
        session_factory = async_sessionmaker(engine, expire_on_commit=False)
        async with session_factory() as session:
            user = (await session.execute(select(User))).scalar_one()
        await engine.dispose()
        return user

    user = asyncio.run(get_user())

    captured = capsys.readouterr()
    output = captured.out + captured.err
    assert user.username == "manager.test"
    assert user.username_normalized == "manager.test"
    assert user.is_active
    assert password not in output
    assert user.password_hash not in output


def test_create_user_cli_rejects_duplicate_normalized_username(
    monkeypatch: pytest.MonkeyPatch,
    tmp_path,
) -> None:
    """Normalized usernames are unique even when presentation casing differs."""
    database_url = f"sqlite+aiosqlite:///{tmp_path / 'users.db'}"
    monkeypatch.setenv("DATABASE_URL", database_url)
    monkeypatch.setenv("CR_INITIAL_PASSWORD", secrets.token_urlsafe(24))

    async def create_tables() -> None:
        engine = create_async_engine(database_url)
        async with engine.begin() as connection:
            await connection.run_sync(Base.metadata.create_all)
        await engine.dispose()

    asyncio.run(create_tables())

    from app.cli.create_user import main

    assert main(["--username", "manager.test", "--role", "PROJECT_MANAGER"]) == 0
    with pytest.raises(SystemExit) as exc_info:
        main(["--username", " Manager.Test ", "--role", "PROJECT_MANAGER"])
    assert exc_info.value.code != 0
