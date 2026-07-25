"""Upload session schemas."""

from __future__ import annotations

from datetime import datetime
import uuid

from pydantic import BaseModel, ConfigDict, Field, field_validator

from app.models.upload import UploadStatus


class UploadSessionCreate(BaseModel):
    """Payload to create or resume an upload session."""

    device_id: uuid.UUID
    idempotency_key: str = Field(
        ...,
        description="64-character lowercase hex idempotency key",
    )
    content_sha256: str = Field(
        ...,
        description="64-character lowercase hex SHA-256 hash of total content",
    )
    total_size: int = Field(..., gt=0, description="Total upload size in bytes")
    original_filename: str = Field(
        ...,
        min_length=1,
        max_length=255,
        description="Original filename metadata only; never used as a storage path",
    )
    content_type: str = Field(
        ...,
        min_length=1,
        max_length=255,
        description="Content MIME type metadata",
    )

    @field_validator("idempotency_key", "content_sha256")
    @classmethod
    def validate_hex_64(cls, v: str) -> str:
        """Enforce 64-character lowercase hex format."""
        if len(v) != 64 or not all(c in "0123456789abcdef" for c in v):
            raise ValueError("Must be a 64-character lowercase hex string")
        return v

    @field_validator("original_filename", "content_type")
    @classmethod
    def validate_nonblank_metadata(cls, value: str) -> str:
        trimmed = value.strip()
        if not trimmed:
            raise ValueError("Must not be blank")
        return trimmed


class UploadSessionResponse(BaseModel):
    """Schema representing an upload session response."""

    id: uuid.UUID
    device_id: uuid.UUID
    idempotency_key: str
    content_sha256: str
    total_size: int
    received_bytes: int
    original_filename: str
    content_type: str
    status: UploadStatus
    created_at: datetime
    updated_at: datetime
    completed_at: datetime | None = None

    model_config = ConfigDict(from_attributes=True)
