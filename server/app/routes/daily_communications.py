"""Routes for daily communication lists."""

from __future__ import annotations

from datetime import date
import uuid

from fastapi import APIRouter, Depends, HTTPException, status
from sqlalchemy.ext.asyncio import AsyncSession

from app.database import get_db
from app.schemas.daily_communication import (
    CommunicationRoundEnd,
    CommunicationRoundResponse,
    CommunicationRoundStart,
    DailyCommunicationListCreate,
    DailyCommunicationListResponse,
)
from app.services import daily_communication_service

router = APIRouter(tags=["daily-communications"])


@router.post(
    "/api/projects/{project_id}/daily-lists",
    response_model=DailyCommunicationListResponse,
    status_code=status.HTTP_201_CREATED,
)
async def create_daily_list(
    project_id: uuid.UUID,
    payload: DailyCommunicationListCreate,
    db: AsyncSession = Depends(get_db),
) -> DailyCommunicationListResponse:
    """Create one ordered list authored by a project manager."""
    try:
        return await daily_communication_service.create_daily_list(
            db,
            project_id,
            payload,
        )
    except daily_communication_service.DailyListNotFoundError as exc:
        raise HTTPException(status_code=404, detail=str(exc)) from exc
    except daily_communication_service.DailyListConflictError as exc:
        raise HTTPException(status_code=409, detail=str(exc)) from exc


@router.get(
    "/api/daily-lists/{list_id}",
    response_model=DailyCommunicationListResponse,
)
async def get_daily_list(
    list_id: uuid.UUID,
    db: AsyncSession = Depends(get_db),
) -> DailyCommunicationListResponse:
    """Return one daily list in project-manager order."""
    daily_list = await daily_communication_service.get_daily_list(db, list_id)
    if daily_list is None:
        raise HTTPException(status_code=404, detail="Daily communication list not found")
    return daily_list


@router.post(
    "/api/daily-lists/{list_id}/items/{item_id}/rounds",
    response_model=CommunicationRoundResponse,
    status_code=status.HTTP_201_CREATED,
)
async def start_communication_round(
    list_id: uuid.UUID,
    item_id: uuid.UUID,
    payload: CommunicationRoundStart,
    db: AsyncSession = Depends(get_db),
) -> CommunicationRoundResponse:
    """Start a round only after the teacher explicitly selects a list item."""
    try:
        return await daily_communication_service.start_round(
            db,
            list_id,
            item_id,
            payload.round_type,
        )
    except daily_communication_service.DailyListNotFoundError as exc:
        raise HTTPException(status_code=404, detail=str(exc)) from exc
    except daily_communication_service.DailyListConflictError as exc:
        raise HTTPException(status_code=409, detail=str(exc)) from exc


@router.post(
    "/api/communication-rounds/{round_id}/end",
    response_model=CommunicationRoundResponse,
)
async def end_communication_round(
    round_id: uuid.UUID,
    payload: CommunicationRoundEnd,
    db: AsyncSession = Depends(get_db),
) -> CommunicationRoundResponse:
    """End and save the current round without automatically starting another."""
    try:
        return await daily_communication_service.end_round(
            db,
            round_id,
            payload.result,
        )
    except daily_communication_service.DailyListNotFoundError as exc:
        raise HTTPException(status_code=404, detail=str(exc)) from exc


@router.get(
    "/api/teachers/{teacher_id}/daily-lists/{business_date}",
    response_model=DailyCommunicationListResponse,
)
async def get_teacher_daily_list(
    teacher_id: uuid.UUID,
    business_date: date,
    db: AsyncSession = Depends(get_db),
) -> DailyCommunicationListResponse:
    """Return the project-manager-authored list for a teacher and date."""
    daily_list = await daily_communication_service.get_teacher_daily_list(
        db,
        teacher_id,
        business_date,
    )
    if daily_list is None:
        raise HTTPException(status_code=404, detail="Daily communication list not found")
    return daily_list


@router.get(
    "/api/devices/{device_id}/daily-lists/{business_date}",
    response_model=DailyCommunicationListResponse,
)
async def get_device_daily_list(
    device_id: uuid.UUID,
    business_date: date,
    db: AsyncSession = Depends(get_db),
) -> DailyCommunicationListResponse:
    """Return a work phone's list using its active teacher binding."""
    daily_list = await daily_communication_service.get_device_daily_list(
        db,
        device_id,
        business_date,
    )
    if daily_list is None:
        raise HTTPException(status_code=404, detail="Daily communication list not found")
    return daily_list
