"""Upload service handling sequential chunked resumable upload logic."""

from __future__ import annotations

import asyncio
from datetime import datetime, timezone
import hashlib
import os
import uuid

from fastapi import HTTPException, Request, status
from sqlalchemy import select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from app.config import Settings
from app.models.device import Device
from app.models.upload import UploadSession, UploadStatus
from app.schemas.upload import UploadSessionCreate

_session_locks: dict[uuid.UUID, asyncio.Lock] = {}
_locks_guard: asyncio.Lock = asyncio.Lock()


async def get_session_lock(session_id: uuid.UUID) -> asyncio.Lock:
    """Retrieve or create a process-local asyncio Lock for an upload session.

    Limitations:
        This lock implementation is process-local and suitable for single-process,
        single-node MVP deployments. In multi-worker or distributed environments,
        a distributed locking mechanism (such as Redis-based locks) must be used.
    """
    async with _locks_guard:
        if session_id not in _session_locks:
            _session_locks[session_id] = asyncio.Lock()
        return _session_locks[session_id]


async def create_or_resume_session(
    db: AsyncSession,
    settings: Settings,
    payload: UploadSessionCreate,
) -> tuple[UploadSession, bool]:
    """Create a new upload session or resume an existing one if metadata matches.

    Returns:
        (session, created): A tuple containing the UploadSession and a boolean
        indicating True if created (HTTP 201) or False if resumed (HTTP 200).
    """
    if payload.total_size > settings.MAX_UPLOAD_SIZE_BYTES:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail=f"total_size ({payload.total_size}) exceeds maximum allowed upload size ({settings.MAX_UPLOAD_SIZE_BYTES} bytes)",
        )

    device = await db.get(Device, payload.device_id)
    if device is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Device not found",
        )

    stmt = select(UploadSession).where(
        UploadSession.device_id == payload.device_id,
        UploadSession.idempotency_key == payload.idempotency_key,
    )
    result = await db.execute(stmt)
    existing = result.scalar_one_or_none()

    def metadata_matches(candidate: UploadSession) -> bool:
        return (
            candidate.content_sha256 == payload.content_sha256
            and candidate.total_size == payload.total_size
            and candidate.original_filename == payload.original_filename
            and candidate.content_type == payload.content_type
        )

    if existing is not None:
        if metadata_matches(existing):
            return existing, False
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="Metadata mismatch for existing idempotency key",
        )

    session = UploadSession(
        device_id=payload.device_id,
        idempotency_key=payload.idempotency_key,
        content_sha256=payload.content_sha256,
        total_size=payload.total_size,
        received_bytes=0,
        original_filename=payload.original_filename,
        content_type=payload.content_type,
        status=UploadStatus.PENDING,
    )
    db.add(session)
    try:
        await db.commit()
    except IntegrityError:
        # An immediate and periodic sync may attempt the same idempotency key
        # concurrently. Resolve the unique-key race as a normal resume.
        await db.rollback()
        result = await db.execute(stmt)
        concurrent = result.scalar_one_or_none()
        if concurrent is not None and metadata_matches(concurrent):
            return concurrent, False
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="Metadata mismatch for existing idempotency key",
        )
    await db.refresh(session)
    return session, True


async def get_upload_session(db: AsyncSession, upload_id: uuid.UUID) -> UploadSession:
    """Retrieve an upload session by ID or raise 404."""
    session = await db.get(UploadSession, upload_id)
    if session is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Upload session not found",
        )
    return session


async def write_chunk(
    db: AsyncSession,
    settings: Settings,
    upload_id: uuid.UUID,
    upload_offset: int,
    request: Request,
) -> UploadSession:
    """Stream request body into temporary chunk file, then append to part file under lock."""
    session = await db.get(UploadSession, upload_id)
    if session is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Upload session not found",
        )

    if session.status != UploadStatus.PENDING:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="Session is not pending",
        )

    if upload_offset != session.received_bytes:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail={
                "message": "Offset mismatch",
                "expected_offset": session.received_bytes,
            },
        )

    os.makedirs(settings.UPLOAD_DIR, exist_ok=True)
    tmp_path = os.path.join(
        settings.UPLOAD_DIR,
        f"tmp_{session.id}_{uuid.uuid4().hex}.tmp",
    )

    chunk_bytes_count = 0
    try:
        with open(tmp_path, "wb") as f_tmp:
            async for chunk in request.stream():
                if not chunk:
                    continue
                chunk_bytes_count += len(chunk)
                if chunk_bytes_count > settings.MAX_CHUNK_SIZE_BYTES:
                    raise HTTPException(
                        status_code=status.HTTP_400_BAD_REQUEST,
                        detail=f"Chunk size exceeds MAX_CHUNK_SIZE_BYTES ({settings.MAX_CHUNK_SIZE_BYTES} bytes)",
                    )
                if session.received_bytes + chunk_bytes_count > session.total_size:
                    raise HTTPException(
                        status_code=status.HTTP_400_BAD_REQUEST,
                        detail="Chunk size exceeds remaining total upload size",
                    )
                f_tmp.write(chunk)

        if chunk_bytes_count == 0:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Chunk cannot be empty",
            )

        lock = await get_session_lock(session.id)
        async with lock:
            await db.refresh(session)
            if session.status != UploadStatus.PENDING:
                raise HTTPException(
                    status_code=status.HTTP_409_CONFLICT,
                    detail="Session is not pending",
                )
            if upload_offset != session.received_bytes:
                raise HTTPException(
                    status_code=status.HTTP_409_CONFLICT,
                    detail={
                        "message": "Offset mismatch",
                        "expected_offset": session.received_bytes,
                    },
                )

            part_path = os.path.join(settings.UPLOAD_DIR, f"{session.id}.part")

            def append_chunk_to_part(p_path: str, t_path: str, offset: int) -> None:
                mode = "r+b" if os.path.exists(p_path) else "w+b"
                with open(p_path, mode) as f_part:
                    f_part.seek(offset)
                    f_part.truncate(offset)
                    with open(t_path, "rb") as f_tmp_read:
                        while True:
                            buf = f_tmp_read.read(65536)
                            if not buf:
                                break
                            f_part.write(buf)
                    f_part.flush()
                    os.fsync(f_part.fileno())

            await asyncio.to_thread(append_chunk_to_part, part_path, tmp_path, session.received_bytes)

            session.received_bytes += chunk_bytes_count
            session.updated_at = datetime.now(timezone.utc)
            await db.commit()
            await db.refresh(session)
            return session
    finally:
        if os.path.exists(tmp_path):
            try:
                os.remove(tmp_path)
            except OSError:
                pass


async def complete_session(
    db: AsyncSession,
    settings: Settings,
    upload_id: uuid.UUID,
) -> UploadSession:
    """Verify session completion, check file SHA-256, rename .part to .bin, and mark COMPLETED."""
    session = await db.get(UploadSession, upload_id)
    if session is None:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Upload session not found",
        )

    lock = await get_session_lock(session.id)
    async with lock:
        await db.refresh(session)

        part_path = os.path.join(settings.UPLOAD_DIR, f"{session.id}.part")
        bin_path = os.path.join(settings.UPLOAD_DIR, f"{session.id}.bin")

        if session.status == UploadStatus.COMPLETED:
            return session

        bin_exists = await asyncio.to_thread(os.path.exists, bin_path)
        if bin_exists:
            def verify_bin_file() -> tuple[str, int]:
                hasher = hashlib.sha256()
                size = 0
                with open(bin_path, "rb") as f:
                    while chunk := f.read(65536):
                        hasher.update(chunk)
                        size += len(chunk)
                return hasher.hexdigest(), size

            sha256_hex, file_size = await asyncio.to_thread(verify_bin_file)
            if sha256_hex.lower() == session.content_sha256.lower() and file_size == session.total_size:
                session.received_bytes = session.total_size
                session.status = UploadStatus.COMPLETED
                if session.completed_at is None:
                    session.completed_at = datetime.now(timezone.utc)
                session.updated_at = datetime.now(timezone.utc)
                await db.commit()
                await db.refresh(session)
                return session

        if session.received_bytes != session.total_size:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail=f"Upload incomplete: received_bytes ({session.received_bytes}) does not match total_size ({session.total_size})",
            )

        part_exists = await asyncio.to_thread(os.path.exists, part_path)
        if not part_exists:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Part file missing from server storage",
            )

        def verify_and_hash_part() -> tuple[str, int]:
            hasher = hashlib.sha256()
            size = 0
            with open(part_path, "rb") as f:
                while chunk := f.read(65536):
                    hasher.update(chunk)
                    size += len(chunk)
            return hasher.hexdigest(), size

        sha256_hex, file_size = await asyncio.to_thread(verify_and_hash_part)

        if file_size != session.total_size or sha256_hex.lower() != session.content_sha256.lower():
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="File SHA-256 hash mismatch or size mismatch",
            )

        def atomic_rename() -> None:
            os.replace(part_path, bin_path)

        await asyncio.to_thread(atomic_rename)

        now_utc = datetime.now(timezone.utc)
        session.status = UploadStatus.COMPLETED
        session.completed_at = now_utc
        session.updated_at = now_utc
        await db.commit()
        await db.refresh(session)
        return session
