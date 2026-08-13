"""Pydantic request and response schemas for web authentication."""

from __future__ import annotations

import uuid

from pydantic import BaseModel, ConfigDict, field_validator

from app.models.auth import UserRole


class LoginRequest(BaseModel):
    """Credentials for starting a browser session."""

    username: str
    password: str

    @field_validator("username")
    @classmethod
    def normalize_username(cls, value: str) -> str:
        """Trim user input before authentication."""
        value = value.strip()
        if not value:
            raise ValueError("Username must not be blank")
        return value


class AuthUserResponse(BaseModel):
    """Safe public representation of a web user."""

    id: uuid.UUID
    username: str
    role: UserRole

    model_config = ConfigDict(from_attributes=True)


class AuthResponse(BaseModel):
    """Authenticated user and their CSRF token."""

    user: AuthUserResponse
    csrf_token: str
