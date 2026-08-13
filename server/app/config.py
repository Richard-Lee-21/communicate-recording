"""Application configuration backed by environment variables."""

from __future__ import annotations

from functools import lru_cache

from typing import Literal

from pydantic import model_validator
from pydantic_settings import BaseSettings


class Settings(BaseSettings):
    """Server settings loaded from environment / .env file."""

    DATABASE_URL: str = "sqlite+aiosqlite:///./app.db"
    UPLOAD_DIR: str = "./uploads"
    MAX_UPLOAD_SIZE_BYTES: int = 2147483648
    MAX_CHUNK_SIZE_BYTES: int = 8388608
    ENVIRONMENT: Literal["development", "test", "production"] = "development"
    SESSION_SECRET: str = "development-only-change-me"
    SESSION_TTL_SECONDS: int = 43200
    SESSION_COOKIE_NAME: str = "cr_session"
    WEB_DIST_DIR: str = "../web/dist"
    ENABLE_LEGACY_UNAUTHENTICATED_DEVICE_API: bool | None = None

    model_config = {"env_file": ".env", "env_file_encoding": "utf-8"}

    @model_validator(mode="after")
    def validate_production_secrets(self) -> "Settings":
        """Reject the development session secret in production."""
        if self.ENVIRONMENT == "production":
            if self.SESSION_SECRET == "development-only-change-me":
                raise ValueError("SESSION_SECRET must be changed in production")
            if self.ENABLE_LEGACY_UNAUTHENTICATED_DEVICE_API is True:
                raise ValueError("legacy unauthenticated device API cannot be enabled in production")
        return self

    @property
    def legacy_unauthenticated_device_api_enabled(self) -> bool:
        """Keep legacy Android compatibility only in non-production environments."""
        if self.ENABLE_LEGACY_UNAUTHENTICATED_DEVICE_API is not None:
            return self.ENABLE_LEGACY_UNAUTHENTICATED_DEVICE_API
        return self.ENVIRONMENT in {"development", "test"}

    @property
    def session_cookie_secure(self) -> bool:
        """Cookies are secure-only in production."""
        return self.ENVIRONMENT == "production"


@lru_cache
def get_settings() -> Settings:
    """Return a cached Settings instance."""
    return Settings()
