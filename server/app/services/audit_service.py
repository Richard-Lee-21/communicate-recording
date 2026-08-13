"""Append-only audit event helpers."""

from __future__ import annotations

from typing import Any
import uuid

from app.models.audit_event import AuditEvent


def record_audit_event(*, project_id: uuid.UUID, actor_user_id: uuid.UUID, action: str, target_type: str, target_id: uuid.UUID, details_json: dict[str, Any] | None = None) -> AuditEvent:
    return AuditEvent(project_id=project_id, actor_user_id=actor_user_id, action=action, target_type=target_type, target_id=target_id, details_json=details_json or {})
