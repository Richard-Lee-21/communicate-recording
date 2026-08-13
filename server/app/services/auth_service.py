"""Persistence operations for browser authentication sessions."""

from __future__ import annotations

from datetime import datetime, timedelta, timezone
import secrets

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession
from sqlalchemy.orm import joinedload

from app.models.auth import User, WebSession
from app.security import hash_session_token, verify_password

_DUMMY_PASSWORD_HASH = (
    "$argon2id$v=19$m=65536,t=3,p=4$U8Nsjl6hNsWfW3YWwEDJYg$"
    "aJ34GB9NPgVnfGNIZqrAgiXM0bfILwWnxqrFNFcB4wQ"
)


def normalize_username(username: str) -> str:
    """Canonicalize usernames for case-insensitive unique lookup."""
    return username.strip().casefold()


async def authenticate_user(db: AsyncSession, username: str, password: str) -> User | None:
    """Find and verify an active user without exposing auth failure reasons."""
    result = await db.execute(select(User).where(User.username_normalized == normalize_username(username)))
    user = result.scalar_one_or_none()
    password_hash = user.password_hash if user is not None else _DUMMY_PASSWORD_HASH
    password_is_valid = verify_password(password, password_hash)
    if user is None or not user.is_active or not password_is_valid:
        return None
    return user


async def create_web_session(db: AsyncSession, user: User, ttl_seconds: int) -> tuple[WebSession, str]:
    """Create a revocable opaque session and return its raw browser token once."""
    token = secrets.token_urlsafe(48)
    web_session = WebSession(
        user_id=user.id,
        token_hash=hash_session_token(token),
        expires_at=datetime.now(timezone.utc) + timedelta(seconds=ttl_seconds),
    )
    db.add(web_session)
    await db.commit()
    await db.refresh(web_session)
    return web_session, token


async def get_active_session(db: AsyncSession, token: str) -> WebSession | None:
    """Return a non-revoked, non-expired session and user for a raw token."""
    result = await db.execute(
        select(WebSession)
        .options(joinedload(WebSession.user))
        .where(WebSession.token_hash == hash_session_token(token))
    )
    web_session = result.scalar_one_or_none()
    if web_session is None:
        return None
    now = datetime.now(timezone.utc)
    expires_at = web_session.expires_at
    if expires_at.tzinfo is None:
        expires_at = expires_at.replace(tzinfo=timezone.utc)
    if web_session.revoked_at is not None or expires_at <= now or not web_session.user.is_active:
        return None
    return web_session


async def revoke_web_session(db: AsyncSession, web_session: WebSession) -> None:
    """Mark the current browser session revoked."""
    web_session.revoked_at = datetime.now(timezone.utc)
    await db.commit()
