"""FastAPI router for resumable chunked upload API."""

from __future__ import annotations

import uuid

from fastapi import APIRouter, Depends, Header, Request, Response, status
from sqlalchemy.ext.asyncio import AsyncSession

from app.config import Settings, get_settings
from app.database import get_db
from app.models.upload import UploadSession
from app.schemas.upload import UploadSessionCreate, UploadSessionResponse
from app.services.upload_service import (
    complete_session,
    create_or_resume_session,
    get_upload_session,
    write_chunk,
)

router = APIRouter(prefix="/api/uploads", tags=["uploads"])


@router.post("/create-or-resume", response_model=UploadSessionResponse)
async def create_or_resume_upload(
    payload: UploadSessionCreate,
    response: Response,
    db: AsyncSession = Depends(get_db),
    settings: Settings = Depends(get_settings),
) -> UploadSession:
    """Create a new upload session or resume an existing session if metadata matches."""
    session, created = await create_or_resume_session(db, settings, payload)
    if created:
        response.status_code = status.HTTP_201_CREATED
    else:
        response.status_code = status.HTTP_200_OK
    return session


@router.get("/{upload_id}", response_model=UploadSessionResponse)
async def get_upload_status(
    upload_id: uuid.UUID,
    db: AsyncSession = Depends(get_db),
) -> UploadSession:
    """Get status of an upload session by ID."""
    return await get_upload_session(db, upload_id)


@router.put("/{upload_id}/chunks", response_model=UploadSessionResponse)
async def upload_session_chunk(
    upload_id: uuid.UUID,
    request: Request,
    upload_offset: int = Header(..., alias="Upload-Offset"),
    db: AsyncSession = Depends(get_db),
    settings: Settings = Depends(get_settings),
) -> UploadSession:
    """Upload a sequential chunk for an existing PENDING upload session."""
    return await write_chunk(db, settings, upload_id, upload_offset, request)


@router.post("/{upload_id}/complete", response_model=UploadSessionResponse)
async def complete_upload_session(
    upload_id: uuid.UUID,
    db: AsyncSession = Depends(get_db),
    settings: Settings = Depends(get_settings),
) -> UploadSession:
    """Complete an upload session, verifying SHA-256 and committing target file."""
    return await complete_session(db, settings, upload_id)
