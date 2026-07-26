"""Integration and unit tests for resumable chunked upload API."""

from collections.abc import AsyncIterator
import hashlib
import os
from pathlib import Path
import uuid
from unittest.mock import AsyncMock, MagicMock

import pytest
from httpx import ASGITransport, AsyncClient
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import (
    AsyncSession,
    async_sessionmaker,
)

from alembic.config import Config
from alembic import command
from app.config import Settings, get_settings
from app.database import Base, build_engine, get_db, get_session
from app.main import create_app
from app.models.device import Device
from app.models.upload import UploadSession, UploadStatus
from app.schemas.upload import UploadSessionCreate
from app.services.upload_service import create_or_resume_session


@pytest.fixture
async def setup_test_env(tmp_path: Path) -> AsyncIterator[tuple[AsyncClient, async_sessionmaker[AsyncSession], Device, Settings]]:
    """Set up in-memory DB, temp upload dir, a registered Device, and test AsyncClient."""
    upload_dir = str(tmp_path / "uploads")
    os.makedirs(upload_dir, exist_ok=True)

    test_settings = Settings(
        DATABASE_URL="sqlite+aiosqlite:///:memory:",
        UPLOAD_DIR=upload_dir,
        MAX_UPLOAD_SIZE_BYTES=1024 * 1024,  # 1 MB for testing
        MAX_CHUNK_SIZE_BYTES=128,  # 128 bytes chunk limit for testing
    )

    engine = build_engine("sqlite+aiosqlite:///:memory:")
    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)

    session_factory = async_sessionmaker(engine, class_=AsyncSession, expire_on_commit=False)

    # Seed test device
    async with session_factory() as session:
        device = Device(device_key="test-device-key-001", name="Test Phone")
        session.add(device)
        await session.commit()
        await session.refresh(device)
        device_id = device.id

    async def db_override() -> AsyncIterator[AsyncSession]:
        async with session_factory() as session:
            yield session

    def settings_override() -> Settings:
        return test_settings

    app = create_app()
    app.dependency_overrides[get_db] = db_override
    app.dependency_overrides[get_session] = db_override
    app.dependency_overrides[get_settings] = settings_override

    async with AsyncClient(
        transport=ASGITransport(app=app),
        base_url="http://test",
    ) as client:
        yield client, session_factory, device, test_settings

    await engine.dispose()


@pytest.mark.asyncio
async def test_create_upload_session(setup_test_env) -> None:
    client, _, device, _ = setup_test_env

    idempotency_key = "1" * 64
    content_sha256 = "a" * 64

    payload = {
        "device_id": str(device.id),
        "idempotency_key": idempotency_key,
        "content_sha256": content_sha256,
        "total_size": 1000,
        "original_filename": "sample_recording.wav",
        "content_type": "audio/wav",
    }

    res = await client.post("/api/uploads/create-or-resume", json=payload)
    assert res.status_code == 201
    data = res.json()

    assert data["device_id"] == str(device.id)
    assert data["idempotency_key"] == idempotency_key
    assert data["content_sha256"] == content_sha256
    assert data["total_size"] == 1000
    assert data["received_bytes"] == 0
    assert data["status"] == "PENDING"
    assert data["original_filename"] == "sample_recording.wav"
    assert data["content_type"] == "audio/wav"
    assert "id" in data
    assert data["completed_at"] is None


@pytest.mark.asyncio
async def test_get_upload_session_success(setup_test_env) -> None:
    client, _, device, _ = setup_test_env
    payload = {
        "device_id": str(device.id),
        "idempotency_key": "d" * 64,
        "content_sha256": "3" * 64,
        "total_size": 321,
        "original_filename": "status.wav",
        "content_type": "audio/wav",
    }

    create_response = await client.post("/api/uploads/create-or-resume", json=payload)
    assert create_response.status_code == 201
    upload_id = create_response.json()["id"]

    response = await client.get(f"/api/uploads/{upload_id}")

    assert response.status_code == 200
    data = response.json()
    assert data["id"] == upload_id
    assert data["status"] == "PENDING"
    assert data["received_bytes"] == 0
    for field in (
        "device_id",
        "idempotency_key",
        "content_sha256",
        "total_size",
        "original_filename",
        "content_type",
    ):
        assert data[field] == payload[field]


@pytest.mark.asyncio
async def test_resume_upload_session(setup_test_env) -> None:
    client, session_factory, device, settings = setup_test_env

    idempotency_key = "2" * 64
    content_sha256 = "b" * 64

    payload = {
        "device_id": str(device.id),
        "idempotency_key": idempotency_key,
        "content_sha256": content_sha256,
        "total_size": 200,
        "original_filename": "audio.wav",
        "content_type": "audio/wav",
    }

    # First call: 201 Created
    res1 = await client.post("/api/uploads/create-or-resume", json=payload)
    assert res1.status_code == 201
    upload_id = res1.json()["id"]

    # Write partial chunk of 50 bytes
    res_chunk = await client.put(
        f"/api/uploads/{upload_id}/chunks",
        content=b"x" * 50,
        headers={"Upload-Offset": "0"},
    )
    assert res_chunk.status_code == 200
    assert res_chunk.json()["received_bytes"] == 50

    # Resume call with identical metadata: 200 OK returning updated received_bytes
    res2 = await client.post("/api/uploads/create-or-resume", json=payload)
    assert res2.status_code == 200
    data2 = res2.json()
    assert data2["id"] == upload_id
    assert data2["received_bytes"] == 50
    assert data2["status"] == "PENDING"


@pytest.mark.asyncio
async def test_metadata_conflict(setup_test_env) -> None:
    client, _, device, _ = setup_test_env

    idempotency_key = "3" * 64

    payload = {
        "device_id": str(device.id),
        "idempotency_key": idempotency_key,
        "content_sha256": "c" * 64,
        "total_size": 500,
        "original_filename": "first.wav",
        "content_type": "audio/wav",
    }

    res1 = await client.post("/api/uploads/create-or-resume", json=payload)
    assert res1.status_code == 201

    # Conflict: mismatched total_size
    conflict_payload = dict(payload, total_size=600)
    res_conflict = await client.post("/api/uploads/create-or-resume", json=conflict_payload)
    assert res_conflict.status_code == 409
    assert "Metadata mismatch" in res_conflict.json()["detail"]


@pytest.mark.asyncio
async def test_unknown_device_or_session(setup_test_env) -> None:
    client, _, _, _ = setup_test_env
    random_uuid = str(uuid.uuid4())

    # Create session with non-existent device -> 404
    payload = {
        "device_id": random_uuid,
        "idempotency_key": "4" * 64,
        "content_sha256": "d" * 64,
        "total_size": 100,
        "original_filename": "test.wav",
        "content_type": "audio/wav",
    }
    res_create = await client.post("/api/uploads/create-or-resume", json=payload)
    assert res_create.status_code == 404
    assert res_create.json()["detail"] == "Device not found"

    # Get unknown session -> 404
    res_get = await client.get(f"/api/uploads/{random_uuid}")
    assert res_get.status_code == 404

    # Put chunk for unknown session -> 404
    res_put = await client.put(
        f"/api/uploads/{random_uuid}/chunks",
        content=b"hello",
        headers={"Upload-Offset": "0"},
    )
    assert res_put.status_code == 404

    # Complete unknown session -> 404
    res_comp = await client.post(f"/api/uploads/{random_uuid}/complete")
    assert res_comp.status_code == 404


@pytest.mark.asyncio
async def test_sequential_chunks(setup_test_env) -> None:
    client, _, device, settings = setup_test_env
    file_content = (b"A" * 30) + (b"B" * 30)

    payload = {
        "device_id": str(device.id),
        "idempotency_key": "5" * 64,
        "content_sha256": hashlib.sha256(file_content).hexdigest(),
        "total_size": len(file_content),
        "original_filename": "seq.wav",
        "content_type": "audio/wav",
    }

    res_create = await client.post("/api/uploads/create-or-resume", json=payload)
    upload_id = res_create.json()["id"]

    # Chunk 1: 30 bytes at offset 0
    res_c1 = await client.put(
        f"/api/uploads/{upload_id}/chunks",
        content=b"A" * 30,
        headers={"Upload-Offset": "0"},
    )
    assert res_c1.status_code == 200
    assert res_c1.json()["received_bytes"] == 30

    # Chunk 2: 30 bytes at offset 30
    res_c2 = await client.put(
        f"/api/uploads/{upload_id}/chunks",
        content=b"B" * 30,
        headers={"Upload-Offset": "30"},
    )
    assert res_c2.status_code == 200
    assert res_c2.json()["received_bytes"] == 60

    res_complete = await client.post(f"/api/uploads/{upload_id}/complete")
    assert res_complete.status_code == 200
    assert res_complete.json()["status"] == "COMPLETED"
    assert (Path(settings.UPLOAD_DIR) / f"{upload_id}.bin").read_bytes() == file_content


@pytest.mark.asyncio
async def test_create_or_resume_recovers_from_unique_key_race() -> None:
    device_id = uuid.uuid4()
    payload = UploadSessionCreate(
        device_id=device_id,
        idempotency_key="e" * 64,
        content_sha256="4" * 64,
        total_size=42,
        original_filename="race.wav",
        content_type="audio/wav",
    )
    concurrent_session = UploadSession(
        id=uuid.uuid4(),
        device_id=device_id,
        idempotency_key=payload.idempotency_key,
        content_sha256=payload.content_sha256,
        total_size=payload.total_size,
        received_bytes=0,
        original_filename=payload.original_filename,
        content_type=payload.content_type,
        status=UploadStatus.PENDING,
    )
    first_result = MagicMock()
    first_result.scalar_one_or_none.return_value = None
    second_result = MagicMock()
    second_result.scalar_one_or_none.return_value = concurrent_session
    db = MagicMock(spec=AsyncSession)
    db.get = AsyncMock(return_value=Device(id=device_id, device_key="race-device", name="Race"))
    db.execute = AsyncMock(side_effect=[first_result, second_result])
    db.commit = AsyncMock(
        side_effect=IntegrityError("insert", {}, Exception("duplicate"))
    )
    db.rollback = AsyncMock()

    returned, created = await create_or_resume_session(db, Settings(), payload)

    assert returned is concurrent_session
    assert created is False
    db.rollback.assert_awaited_once()
    assert db.execute.await_count == 2


@pytest.mark.asyncio
async def test_offset_mismatch(setup_test_env) -> None:
    client, _, device, _ = setup_test_env

    payload = {
        "device_id": str(device.id),
        "idempotency_key": "6" * 64,
        "content_sha256": "f" * 64,
        "total_size": 100,
        "original_filename": "offset.wav",
        "content_type": "audio/wav",
    }

    res_create = await client.post("/api/uploads/create-or-resume", json=payload)
    upload_id = res_create.json()["id"]

    # Send chunk with wrong offset 10 instead of 0 -> 409
    res_err = await client.put(
        f"/api/uploads/{upload_id}/chunks",
        content=b"hello",
        headers={"Upload-Offset": "10"},
    )
    assert res_err.status_code == 409
    detail = res_err.json()["detail"]
    assert detail["expected_offset"] == 0


@pytest.mark.asyncio
async def test_zero_and_oversize_chunk(setup_test_env) -> None:
    client, _, device, settings = setup_test_env

    payload = {
        "device_id": str(device.id),
        "idempotency_key": "7" * 64,
        "content_sha256": "0" * 64,
        "total_size": 500,
        "original_filename": "chunk.wav",
        "content_type": "audio/wav",
    }

    res_create = await client.post("/api/uploads/create-or-resume", json=payload)
    upload_id = res_create.json()["id"]

    # Zero-byte chunk -> 400 Bad Request
    res_zero = await client.put(
        f"/api/uploads/{upload_id}/chunks",
        content=b"",
        headers={"Upload-Offset": "0"},
    )
    assert res_zero.status_code == 400
    assert "empty" in res_zero.json()["detail"].lower()

    # Oversize chunk exceeding MAX_CHUNK_SIZE_BYTES (128 in test settings) -> 400
    res_over = await client.put(
        f"/api/uploads/{upload_id}/chunks",
        content=b"z" * 200,
        headers={"Upload-Offset": "0"},
    )
    assert res_over.status_code == 400
    assert "max_chunk_size_bytes" in res_over.json()["detail"].lower()


@pytest.mark.asyncio
async def test_total_size_overflow(setup_test_env) -> None:
    client, _, device, settings = setup_test_env

    # 1. Total size exceeding MAX_UPLOAD_SIZE_BYTES (1MB in test settings) -> 400
    overflow_payload = {
        "device_id": str(device.id),
        "idempotency_key": "8" * 64,
        "content_sha256": "1" * 64,
        "total_size": settings.MAX_UPLOAD_SIZE_BYTES + 100,
        "original_filename": "huge.wav",
        "content_type": "audio/wav",
    }
    res_overflow = await client.post("/api/uploads/create-or-resume", json=overflow_payload)
    assert res_overflow.status_code == 400
    assert "exceeds maximum allowed upload size" in res_overflow.json()["detail"]

    # 2. Chunk exceeding total upload size -> 400
    normal_payload = {
        "device_id": str(device.id),
        "idempotency_key": "9" * 64,
        "content_sha256": "2" * 64,
        "total_size": 20,
        "original_filename": "small.wav",
        "content_type": "audio/wav",
    }
    res_create = await client.post("/api/uploads/create-or-resume", json=normal_payload)
    upload_id = res_create.json()["id"]

    res_chunk_over = await client.put(
        f"/api/uploads/{upload_id}/chunks",
        content=b"x" * 30,
        headers={"Upload-Offset": "0"},
    )
    assert res_chunk_over.status_code == 400
    assert "exceeds remaining total upload size" in res_chunk_over.json()["detail"]


@pytest.mark.asyncio
async def test_successful_complete_and_file_bytes(setup_test_env) -> None:
    client, _, device, settings = setup_test_env

    file_content = b"Hello, World! Sequential chunked upload completion test."
    content_sha256 = hashlib.sha256(file_content).hexdigest()
    total_size = len(file_content)

    payload = {
        "device_id": str(device.id),
        "idempotency_key": "a" * 64,
        "content_sha256": content_sha256,
        "total_size": total_size,
        "original_filename": "hello.wav",
        "content_type": "audio/wav",
    }

    res_create = await client.post("/api/uploads/create-or-resume", json=payload)
    upload_id = res_create.json()["id"]

    # Upload full content in one chunk
    res_chunk = await client.put(
        f"/api/uploads/{upload_id}/chunks",
        content=file_content,
        headers={"Upload-Offset": "0"},
    )
    assert res_chunk.status_code == 200
    assert res_chunk.json()["received_bytes"] == total_size

    # Complete upload session
    res_comp = await client.post(f"/api/uploads/{upload_id}/complete")
    assert res_comp.status_code == 200
    data_comp = res_comp.json()
    assert data_comp["status"] == "COMPLETED"
    assert data_comp["completed_at"] is not None

    # Verify target .bin file exists on disk and contains exact content bytes
    bin_file_path = os.path.join(settings.UPLOAD_DIR, f"{upload_id}.bin")
    assert os.path.exists(bin_file_path)
    with open(bin_file_path, "rb") as f:
        read_bytes = f.read()
    assert read_bytes == file_content

    # Verify .part file no longer exists
    part_file_path = os.path.join(settings.UPLOAD_DIR, f"{upload_id}.part")
    assert not os.path.exists(part_file_path)


@pytest.mark.asyncio
async def test_hash_mismatch(setup_test_env) -> None:
    client, _, device, _ = setup_test_env

    wrong_sha256 = "0" * 64
    file_content = b"Content with wrong declared hash."

    payload = {
        "device_id": str(device.id),
        "idempotency_key": "b" * 64,
        "content_sha256": wrong_sha256,
        "total_size": len(file_content),
        "original_filename": "mismatch.wav",
        "content_type": "audio/wav",
    }

    res_create = await client.post("/api/uploads/create-or-resume", json=payload)
    upload_id = res_create.json()["id"]

    await client.put(
        f"/api/uploads/{upload_id}/chunks",
        content=file_content,
        headers={"Upload-Offset": "0"},
    )

    # Complete should fail due to hash mismatch -> 400
    res_comp = await client.post(f"/api/uploads/{upload_id}/complete")
    assert res_comp.status_code == 400
    assert "mismatch" in res_comp.json()["detail"].lower()


@pytest.mark.asyncio
async def test_repeated_complete(setup_test_env) -> None:
    client, session_factory, device, settings = setup_test_env

    file_content = b"Repeated complete test data."
    content_sha256 = hashlib.sha256(file_content).hexdigest()

    payload = {
        "device_id": str(device.id),
        "idempotency_key": "c" * 64,
        "content_sha256": content_sha256,
        "total_size": len(file_content),
        "original_filename": "repeat.wav",
        "content_type": "audio/wav",
    }

    res_create = await client.post("/api/uploads/create-or-resume", json=payload)
    upload_id = res_create.json()["id"]

    await client.put(
        f"/api/uploads/{upload_id}/chunks",
        content=file_content,
        headers={"Upload-Offset": "0"},
    )

    # First complete call -> 200 OK
    res_comp1 = await client.post(f"/api/uploads/{upload_id}/complete")
    assert res_comp1.status_code == 200
    assert res_comp1.json()["status"] == "COMPLETED"

    # Second complete call -> 200 OK (idempotent)
    res_comp2 = await client.post(f"/api/uploads/{upload_id}/complete")
    assert res_comp2.status_code == 200
    assert res_comp2.json()["status"] == "COMPLETED"

    # Completed sessions reject additional chunks as a state conflict.
    res_chunk_after_complete = await client.put(
        f"/api/uploads/{upload_id}/chunks",
        content=b"x",
        headers={"Upload-Offset": str(len(file_content))},
    )
    assert res_chunk_after_complete.status_code == 409

    # Test recovery case: .bin exists on disk while DB session status is PENDING
    async with session_factory() as session:
        db_session = await session.get(UploadSession, uuid.UUID(upload_id))
        assert db_session is not None
        db_session.status = UploadStatus.PENDING
        await session.commit()

    # Repeated complete detects existing valid .bin, completes DB transition, returns 200
    res_comp3 = await client.post(f"/api/uploads/{upload_id}/complete")
    assert res_comp3.status_code == 200
    assert res_comp3.json()["status"] == "COMPLETED"


def test_alembic_0002_migration_up_down(
    tmp_path: Path,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    """Verify 0002 in an isolated temporary database."""
    database_path = (tmp_path / "migration.db").as_posix()
    monkeypatch.setenv(
        "DATABASE_URL",
        f"sqlite+aiosqlite:///{database_path}",
    )
    get_settings.cache_clear()
    config = Config("alembic.ini")

    try:
        command.upgrade(config, "head")
        command.downgrade(config, "0001_initial_domain_models")
        command.upgrade(config, "head")
        command.check(config)
    finally:
        get_settings.cache_clear()
