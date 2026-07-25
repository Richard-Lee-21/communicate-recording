"""Application configuration backed by environment variables."""

from __future__ import annotations

from functools import lru_cache

from pydantic_settings import BaseSettings


class Settings(BaseSettings):
    """Server settings loaded from environment / .env file."""

    DATABASE_URL: str = "sqlite+aiosqlite:///./app.db"
    UPLOAD_DIR: str = "./uploads"
    MAX_UPLOAD_SIZE_BYTES: int = 2147483648
    MAX_CHUNK_SIZE_BYTES: int = 8388608

    model_config = {"env_file": ".env", "env_file_encoding": "utf-8"}


@lru_cache
def get_settings() -> Settings:
    """Return a cached Settings instance."""
    return Settings()
