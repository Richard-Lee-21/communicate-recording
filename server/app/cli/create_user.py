"""Create an initial web user using a password supplied only via the environment."""

from __future__ import annotations

import argparse
import asyncio
import os
import sys

from sqlalchemy import select
from sqlalchemy.exc import IntegrityError

from app.models.auth import User, UserRole
from app.security import hash_password
from app.services.auth_service import normalize_username


async def _create_user(username: str, role: UserRole, password: str) -> bool:
    """Persist an active user when the normalized username is unused."""
    normalized = normalize_username(username)
    from sqlalchemy.ext.asyncio import async_sessionmaker, create_async_engine

    database_url = os.environ.get("DATABASE_URL", "sqlite+aiosqlite:///./app.db")
    engine = create_async_engine(database_url)
    session_factory = async_sessionmaker(engine, expire_on_commit=False)
    try:
        async with session_factory() as session:
            existing = await session.execute(select(User.id).where(User.username_normalized == normalized))
            if existing.scalar_one_or_none() is not None:
                return False
            session.add(
                User(
                    username=normalized,
                    username_normalized=normalized,
                    password_hash=hash_password(password),
                    role=role,
                    is_active=True,
                )
            )
            try:
                await session.commit()
            except IntegrityError:
                await session.rollback()
                return False
        return True
    finally:
        await engine.dispose()


def main(argv: list[str] | None = None) -> int:
    """Run the user-creation command without ever echoing the supplied password."""
    parser = argparse.ArgumentParser(description="Create an initial web user")
    parser.add_argument("--username", required=True)
    parser.add_argument("--role", required=True, choices=[role.value for role in UserRole])
    args = parser.parse_args(argv)
    password = os.environ.get("CR_INITIAL_PASSWORD")
    if not password:
        parser.error("CR_INITIAL_PASSWORD must be set")
    if not asyncio.run(_create_user(args.username, UserRole(args.role), password)):
        parser.error("Username already exists")
    print("User created")
    return 0


if __name__ == "__main__":
    sys.exit(main())
