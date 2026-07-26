"""SQLAlchemy 2 async engine, session factory, and declarative Base."""

from __future__ import annotations

from collections.abc import AsyncIterator
from typing import Any

from sqlalchemy import event
from sqlalchemy.ext.asyncio import (
    AsyncEngine,
    AsyncSession,
    async_sessionmaker,
    create_async_engine,
)
from sqlalchemy.orm import DeclarativeBase

from app.config import get_settings


class Base(DeclarativeBase):
    """Declarative base for all ORM models."""


def build_engine(url: str | None = None) -> AsyncEngine:
    """Create an async engine for the given (or default) DATABASE_URL."""
    database_url = url or get_settings().DATABASE_URL
    connect_args: dict[str, bool] = {}
    if database_url.startswith("sqlite"):
        connect_args["check_same_thread"] = False
    async_engine = create_async_engine(database_url, echo=False, connect_args=connect_args)

    if database_url.startswith("sqlite"):

        @event.listens_for(async_engine.sync_engine, "connect")
        def _enable_sqlite_foreign_keys(
            dbapi_connection: Any,
            _connection_record: Any,
        ) -> None:
            cursor = dbapi_connection.cursor()
            try:
                cursor.execute("PRAGMA foreign_keys=ON")
            finally:
                cursor.close()

    return async_engine


engine = build_engine()

async_session_factory = async_sessionmaker(engine, class_=AsyncSession, expire_on_commit=False)


async def get_session() -> AsyncIterator[AsyncSession]:
    """Yield one database session for a request."""
    async with async_session_factory() as session:
        yield session


get_db = get_session
