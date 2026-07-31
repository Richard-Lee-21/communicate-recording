"""Service layer for project-manager-authored daily communication lists."""

from __future__ import annotations

from datetime import date, datetime, timezone
from typing import Any
import uuid

from sqlalchemy import select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession
from sqlalchemy.orm import selectinload

from app.models import (
    CommunicationRoundStatus,
    CommunicationRound,
    CommunicationRoundType,
    Contact,
    DailyCommunicationItem,
    DailyCommunicationList,
    Project,
    Teacher,
    TeacherBinding,
)
from app.schemas.daily_communication import DailyCommunicationListCreate


class DailyListNotFoundError(ValueError):
    """A requested project, teacher, contact or list does not exist."""


class DailyListConflictError(ValueError):
    """The requested list operation conflicts with persisted business state."""


def _as_utc(value: datetime) -> datetime:
    """Normalize SQLite-naive and timezone-aware database values to UTC."""
    if value.tzinfo is None:
        return value.replace(tzinfo=timezone.utc)
    return value.astimezone(timezone.utc)


def _list_query() -> Any:
    return select(DailyCommunicationList).options(
        selectinload(DailyCommunicationList.items).selectinload(
            DailyCommunicationItem.contact
        ),
        selectinload(DailyCommunicationList.items).selectinload(
            DailyCommunicationItem.rounds
        ),
    )


def build_list_response(daily_list: DailyCommunicationList) -> dict[str, object]:
    """Build the API representation with state and counts derived from rounds."""
    item_views: list[dict[str, object]] = []
    communicated_contact_count = 0
    completed_round_count = 0

    for item in sorted(daily_list.items, key=lambda candidate: candidate.position):
        completed = [
            round_
            for round_ in item.rounds
            if round_.status == CommunicationRoundStatus.COMPLETED
        ]
        active = next(
            (
                round_
                for round_ in item.rounds
                if round_.status == CommunicationRoundStatus.ACTIVE
            ),
            None,
        )
        if active is not None:
            status = "ACTIVE"
        elif completed:
            status = "COMMUNICATED"
        else:
            status = "PENDING"

        completed_count = len(completed)
        completed_round_count += completed_count
        if completed_count:
            communicated_contact_count += 1
        item_views.append(
            {
                "id": item.id,
                "position": item.position,
                "contact": item.contact,
                "status": status,
                "completed_round_count": completed_count,
                "active_round_id": active.id if active is not None else None,
            }
        )

    return {
        "id": daily_list.id,
        "project_id": daily_list.project_id,
        "teacher_id": daily_list.teacher_id,
        "business_date": daily_list.business_date,
        "created_by": daily_list.created_by,
        "created_at": _as_utc(daily_list.created_at),
        "items": item_views,
        "communicated_contact_count": communicated_contact_count,
        "completed_round_count": completed_round_count,
    }


def build_round_response(round_: CommunicationRound) -> dict[str, object]:
    """Build a stable UTC API representation for one communication round."""
    return {
        "id": round_.id,
        "daily_list_id": round_.daily_list_id,
        "daily_item_id": round_.daily_item_id,
        "project_id": round_.project_id,
        "contact_id": round_.contact_id,
        "teacher_id": round_.teacher_id,
        "round_type": round_.round_type,
        "status": round_.status,
        "started_at": _as_utc(round_.started_at),
        "ended_at": _as_utc(round_.ended_at) if round_.ended_at is not None else None,
        "result": round_.result,
    }


async def create_daily_list(
    db: AsyncSession,
    project_id: uuid.UUID,
    payload: DailyCommunicationListCreate,
) -> dict[str, object]:
    """Create one fixed-order daily list after validating all business ownership."""
    project = await db.get(Project, project_id)
    if project is None:
        raise DailyListNotFoundError("Project not found")
    teacher = await db.get(Teacher, payload.teacher_id)
    if teacher is None:
        raise DailyListNotFoundError("Teacher not found")

    existing_stmt = select(DailyCommunicationList.id).where(
        DailyCommunicationList.project_id == project_id,
        DailyCommunicationList.teacher_id == payload.teacher_id,
        DailyCommunicationList.business_date == payload.business_date,
    )
    if (await db.execute(existing_stmt)).scalar_one_or_none() is not None:
        raise DailyListConflictError(
            "Daily communication list already exists for project, teacher and date"
        )

    contacts_stmt = select(Contact).where(Contact.id.in_(payload.contact_ids))
    contacts = list((await db.execute(contacts_stmt)).scalars().all())
    if len(contacts) != len(payload.contact_ids):
        raise DailyListNotFoundError("One or more contacts were not found")
    if any(contact.project_id != project_id for contact in contacts):
        raise DailyListConflictError(
            "All contacts must belong to the requested project"
        )
    contacts_by_id = {contact.id: contact for contact in contacts}

    daily_list = DailyCommunicationList(
        project_id=project_id,
        teacher_id=payload.teacher_id,
        business_date=payload.business_date,
        created_by=payload.created_by,
    )
    db.add(daily_list)
    await db.flush()
    db.add_all(
        [
            DailyCommunicationItem(
                daily_list_id=daily_list.id,
                contact_id=contact_id,
                position=position,
            )
            for position, contact_id in enumerate(payload.contact_ids, start=1)
            if contact_id in contacts_by_id
        ]
    )
    await db.commit()
    created = await get_daily_list_model(db, daily_list.id)
    if created is None:
        raise RuntimeError("Created daily communication list could not be reloaded")
    return build_list_response(created)


async def get_daily_list_model(
    db: AsyncSession,
    list_id: uuid.UUID,
) -> DailyCommunicationList | None:
    """Load one list with contacts and rounds needed for derived state."""
    stmt = _list_query().where(DailyCommunicationList.id == list_id)
    return (await db.execute(stmt)).scalar_one_or_none()


async def get_daily_list(
    db: AsyncSession,
    list_id: uuid.UUID,
) -> dict[str, object] | None:
    """Return one list view by ID."""
    daily_list = await get_daily_list_model(db, list_id)
    return build_list_response(daily_list) if daily_list is not None else None


async def get_teacher_daily_list(
    db: AsyncSession,
    teacher_id: uuid.UUID,
    business_date: date,
) -> dict[str, object] | None:
    """Return a teacher's list for one date."""
    stmt = _list_query().where(
        DailyCommunicationList.teacher_id == teacher_id,
        DailyCommunicationList.business_date == business_date,
    )
    daily_list = (await db.execute(stmt)).scalar_one_or_none()
    return build_list_response(daily_list) if daily_list is not None else None


async def get_device_daily_list(
    db: AsyncSession,
    device_id: uuid.UUID,
    business_date: date,
) -> dict[str, object] | None:
    """Resolve a work phone's list through its current teacher binding."""
    binding_stmt = select(TeacherBinding).where(
        TeacherBinding.device_id == device_id,
        TeacherBinding.ended_at.is_(None),
    )
    binding = (await db.execute(binding_stmt)).scalar_one_or_none()
    if binding is None:
        return None
    stmt = _list_query().where(
        DailyCommunicationList.project_id == binding.project_id,
        DailyCommunicationList.teacher_id == binding.teacher_id,
        DailyCommunicationList.business_date == business_date,
    )
    daily_list = (await db.execute(stmt)).scalar_one_or_none()
    return build_list_response(daily_list) if daily_list is not None else None


async def start_round(
    db: AsyncSession,
    list_id: uuid.UUID,
    item_id: uuid.UUID,
    round_type: CommunicationRoundType,
) -> dict[str, object]:
    """Start a teacher-selected round without ending or selecting anything else."""
    daily_list = await db.get(DailyCommunicationList, list_id)
    if daily_list is None:
        raise DailyListNotFoundError("Daily communication list not found")
    item = await db.get(DailyCommunicationItem, item_id)
    if item is None or item.daily_list_id != list_id:
        raise DailyListNotFoundError("Daily communication item not found")

    active_stmt = select(CommunicationRound.id).where(
        CommunicationRound.teacher_id == daily_list.teacher_id,
        CommunicationRound.status == CommunicationRoundStatus.ACTIVE,
    )
    if (await db.execute(active_stmt)).scalar_one_or_none() is not None:
        raise DailyListConflictError(
            "Teacher already has an active communication round"
        )

    round_ = CommunicationRound(
        daily_list_id=daily_list.id,
        daily_item_id=item.id,
        project_id=daily_list.project_id,
        contact_id=item.contact_id,
        teacher_id=daily_list.teacher_id,
        round_type=round_type,
        status=CommunicationRoundStatus.ACTIVE,
    )
    db.add(round_)
    try:
        await db.commit()
    except IntegrityError as exc:
        await db.rollback()
        raise DailyListConflictError(
            "Teacher already has an active communication round"
        ) from exc
    await db.refresh(round_)
    return build_round_response(round_)


async def end_round(
    db: AsyncSession,
    round_id: uuid.UUID,
    result: str | None,
) -> dict[str, object]:
    """End one active round; never starts or selects another contact."""
    round_ = await db.get(CommunicationRound, round_id)
    if round_ is None:
        raise DailyListNotFoundError("Communication round not found")
    if round_.status == CommunicationRoundStatus.COMPLETED:
        return build_round_response(round_)

    round_.status = CommunicationRoundStatus.COMPLETED
    round_.ended_at = datetime.now(timezone.utc)
    round_.result = result
    db.add(round_)
    await db.commit()
    await db.refresh(round_)
    return build_round_response(round_)
