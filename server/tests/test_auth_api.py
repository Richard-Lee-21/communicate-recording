"""Behavioral tests for the secure web authentication API."""

from __future__ import annotations

from collections.abc import AsyncIterator
from dataclasses import dataclass
import secrets

import pytest
from httpx import ASGITransport, AsyncClient
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker, create_async_engine

from app.config import Settings, get_settings
from app.database import Base, get_db, get_session
from app.main import create_app
from app.models.auth import User, UserRole
from app.security import build_csrf_token, hash_password, verify_password


@dataclass
class AuthClient:
    """HTTP client and database factory sharing one temporary database."""

    client: AsyncClient
    session_factory: async_sessionmaker[AsyncSession]
    app: object


@pytest.fixture
async def auth_client() -> AsyncIterator[AuthClient]:
    """Provide a client backed by a disposable in-memory database."""
    engine = create_async_engine("sqlite+aiosqlite:///:memory:")
    async with engine.begin() as connection:
        await connection.run_sync(Base.metadata.create_all)

    session_factory = async_sessionmaker(engine, class_=AsyncSession, expire_on_commit=False)

    async def session_override() -> AsyncIterator[AsyncSession]:
        async with session_factory() as session:
            yield session

    app = create_app()
    app.dependency_overrides[get_db] = session_override
    app.dependency_overrides[get_session] = session_override
    async with AsyncClient(transport=ASGITransport(app=app), base_url="http://test") as client:
        yield AuthClient(client=client, session_factory=session_factory, app=app)
    await engine.dispose()


async def add_user(auth_client: AuthClient, *, active: bool = True) -> tuple[User, str]:
    """Persist a user with a dynamically generated test-only password."""
    password = secrets.token_urlsafe(24)
    user = User(
        username="manager.test",
        username_normalized="manager.test",
        password_hash=hash_password(password),
        role=UserRole.PROJECT_MANAGER,
        is_active=active,
    )
    async with auth_client.session_factory() as session:
        session.add(user)
        await session.commit()
        await session.refresh(user)
    return user, password


def test_argon2_password_hashes_verify_without_exposing_passwords() -> None:
    """Argon2id password hashes accept their source and reject a different value."""
    password = secrets.token_urlsafe(24)
    password_hash = hash_password(password)
    assert verify_password(password, password_hash)
    assert not verify_password(secrets.token_urlsafe(24), password_hash)
    assert password_hash.startswith("$argon2id$")


@pytest.mark.asyncio
async def test_login_normalizes_username_sets_cookie_and_returns_csrf(auth_client: AuthClient) -> None:
    """Login creates an opaque session for a normalized active user."""
    _, password = await add_user(auth_client)

    response = await auth_client.client.post(
        "/api/auth/login",
        json={"username": " Manager.Test ", "password": password},
    )

    assert response.status_code == 200
    assert response.cookies["cr_session"]
    assert response.json()["user"]["username"] == "manager.test"
    assert response.json()["user"]["role"] == "PROJECT_MANAGER"
    assert response.json()["csrf_token"]
    set_cookie = response.headers["set-cookie"]
    assert "HttpOnly" in set_cookie
    assert "SameSite=lax" in set_cookie


@pytest.mark.asyncio
async def test_login_sets_secure_session_cookie_for_production_settings(
    auth_client: AuthClient,
) -> None:
    """Production settings cause the browser session cookie to include Secure."""
    production_settings = Settings(
        ENVIRONMENT="production",
        SESSION_SECRET=secrets.token_urlsafe(32),
    )
    auth_client.app.dependency_overrides[get_settings] = lambda: production_settings
    _, password = await add_user(auth_client)

    response = await auth_client.client.post(
        "/api/auth/login", json={"username": "manager.test", "password": password}
    )

    assert "Secure" in response.headers["set-cookie"]


@pytest.mark.asyncio
async def test_me_returns_current_user_and_session_derived_csrf_token(
    auth_client: AuthClient,
) -> None:
    """A session-backed /me response returns its user and the matching CSRF value."""
    _, password = await add_user(auth_client)
    await auth_client.client.post(
        "/api/auth/login", json={"username": "manager.test", "password": password}
    )

    response = await auth_client.client.get("/api/auth/me")

    assert response.status_code == 200
    assert response.json()["user"] == {
        "id": response.json()["user"]["id"],
        "username": "manager.test",
        "role": "PROJECT_MANAGER",
    }
    assert response.json()["csrf_token"] == build_csrf_token(
        auth_client.client.cookies["cr_session"],
        Settings().SESSION_SECRET,
    )


@pytest.mark.asyncio
async def test_me_rejects_anonymous_requests(auth_client: AuthClient) -> None:
    """The current-user endpoint requires a valid session cookie."""
    assert (await auth_client.client.get("/api/auth/me")).status_code == 401


@pytest.mark.asyncio
async def test_logout_requires_csrf_then_revokes_session(auth_client: AuthClient) -> None:
    """Logout rejects missing CSRF, then revokes the authenticating session."""
    _, password = await add_user(auth_client)
    login = await auth_client.client.post(
        "/api/auth/login",
        json={"username": "manager.test", "password": password},
    )
    csrf_token = login.json()["csrf_token"]

    assert (await auth_client.client.post("/api/auth/logout")).status_code == 403
    response = await auth_client.client.post(
        "/api/auth/logout", headers={"X-CSRF-Token": csrf_token}
    )
    assert response.status_code == 204
    assert "Max-Age=0" in response.headers["set-cookie"]
    assert (await auth_client.client.get("/api/auth/me")).status_code == 401


@pytest.mark.asyncio
async def test_login_error_is_identical_for_unknown_wrong_and_inactive_users(
    auth_client: AuthClient,
) -> None:
    """Authentication failures do not disclose whether a user is usable."""
    _, password = await add_user(auth_client, active=False)
    unknown = await auth_client.client.post(
        "/api/auth/login", json={"username": "unknown", "password": password}
    )
    wrong = await auth_client.client.post(
        "/api/auth/login",
        json={"username": "manager.test", "password": secrets.token_urlsafe(24)},
    )
    inactive = await auth_client.client.post(
        "/api/auth/login", json={"username": "manager.test", "password": password}
    )

    expected = {"detail": "Invalid username or password"}
    assert [(response.status_code, response.json()) for response in (unknown, wrong, inactive)] == [
        (401, expected),
        (401, expected),
        (401, expected),
    ]


@pytest.mark.asyncio
async def test_login_stores_only_a_hash_of_the_session_token(auth_client: AuthClient) -> None:
    """The database never stores the raw session token sent to the browser."""
    _, password = await add_user(auth_client)
    response = await auth_client.client.post(
        "/api/auth/login", json={"username": "manager.test", "password": password}
    )
    token = response.cookies["cr_session"]

    from app.models.auth import WebSession

    async with auth_client.session_factory() as session:
        web_session = (await session.execute(select(WebSession))).scalar_one()
    assert web_session.token_hash != token
    assert web_session.token_hash
