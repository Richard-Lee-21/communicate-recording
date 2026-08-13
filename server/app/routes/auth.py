"""Secure session routes and reusable authentication dependencies."""

from __future__ import annotations

import hmac
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException, Request, Response, status
from sqlalchemy.ext.asyncio import AsyncSession

from app.config import Settings, get_settings
from app.database import get_db
from app.models.auth import User, UserRole, WebSession
from app.schemas.auth import AuthResponse, AuthUserResponse, LoginRequest
from app.security import build_csrf_token
from app.services import auth_service

router = APIRouter(prefix="/api/auth", tags=["authentication"])


def _unauthorized() -> HTTPException:
    return HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Not authenticated")


def _forbidden() -> HTTPException:
    return HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Invalid CSRF token")


async def get_authenticated_session(
    request: Request,
    db: Annotated[AsyncSession, Depends(get_db)],
    settings: Annotated[Settings, Depends(get_settings)],
) -> WebSession:
    """Resolve the active session represented by the HTTP-only cookie."""
    token = request.cookies.get(settings.SESSION_COOKIE_NAME)
    if not token:
        raise _unauthorized()
    web_session = await auth_service.get_active_session(db, token)
    if web_session is None:
        raise _unauthorized()
    return web_session


async def get_current_user(
    web_session: Annotated[WebSession, Depends(get_authenticated_session)],
) -> User:
    """Return the active user bound to an authenticated session."""
    return web_session.user


async def require_csrf(
    request: Request,
    web_session: Annotated[WebSession, Depends(get_authenticated_session)],
    settings: Annotated[Settings, Depends(get_settings)],
) -> WebSession:
    """Require the session-specific HMAC CSRF header on state-changing calls."""
    token = request.cookies.get(settings.SESSION_COOKIE_NAME)
    provided = request.headers.get("X-CSRF-Token")
    expected = build_csrf_token(token or "", settings.SESSION_SECRET)
    if not provided or not hmac.compare_digest(provided, expected):
        raise _forbidden()
    return web_session


def require_roles(*roles: UserRole):
    """Create a user dependency that accepts only one of the requested roles."""
    async def dependency(user: Annotated[User, Depends(get_current_user)]) -> User:
        if user.role not in roles:
            raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Insufficient permissions")
        return user

    return dependency


def _auth_response(user: User, token: str, settings: Settings) -> AuthResponse:
    return AuthResponse(
        user=AuthUserResponse.model_validate(user),
        csrf_token=build_csrf_token(token, settings.SESSION_SECRET),
    )


def _set_session_cookie(response: Response, token: str, settings: Settings) -> None:
    response.set_cookie(
        key=settings.SESSION_COOKIE_NAME,
        value=token,
        httponly=True,
        samesite="lax",
        secure=settings.session_cookie_secure,
        path="/",
        max_age=settings.SESSION_TTL_SECONDS,
    )


@router.post("/login", response_model=AuthResponse)
async def login(
    payload: LoginRequest,
    response: Response,
    db: Annotated[AsyncSession, Depends(get_db)],
    settings: Annotated[Settings, Depends(get_settings)],
) -> AuthResponse:
    """Authenticate credentials and issue an opaque, HTTP-only browser session."""
    user = await auth_service.authenticate_user(db, payload.username, payload.password)
    if user is None:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid username or password")
    _, token = await auth_service.create_web_session(db, user, settings.SESSION_TTL_SECONDS)
    _set_session_cookie(response, token, settings)
    return _auth_response(user, token, settings)


@router.get("/me", response_model=AuthResponse)
async def me(
    request: Request,
    user: Annotated[User, Depends(get_current_user)],
    settings: Annotated[Settings, Depends(get_settings)],
) -> AuthResponse:
    """Return the current user with a freshly derived CSRF token."""
    token = request.cookies[settings.SESSION_COOKIE_NAME]
    return _auth_response(user, token, settings)


@router.post("/logout", status_code=status.HTTP_204_NO_CONTENT)
async def logout(
    response: Response,
    web_session: Annotated[WebSession, Depends(require_csrf)],
    db: Annotated[AsyncSession, Depends(get_db)],
    settings: Annotated[Settings, Depends(get_settings)],
) -> Response:
    """Revoke the current session and remove its browser cookie."""
    await auth_service.revoke_web_session(db, web_session)
    response.delete_cookie(key=settings.SESSION_COOKIE_NAME, path="/")
    response.status_code = status.HTTP_204_NO_CONTENT
    return response
