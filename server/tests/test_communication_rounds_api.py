"""API tests for explicit start, end and repeat communication operations."""

import pytest
from httpx import AsyncClient
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from tests.test_daily_communications_api import api_context, seed_project


async def create_daily_list(
    client: AsyncClient,
    session_factory: async_sessionmaker[AsyncSession],
) -> dict[str, object]:
    """Seed and create one two-person daily list."""
    project, teacher, contacts = await seed_project(session_factory)
    response = await client.post(
        f"/api/projects/{project.id}/daily-lists",
        json={
            "teacher_id": str(teacher.id),
            "business_date": "2026-07-31",
            "created_by": "项目经理王",
            "contact_ids": [str(contact.id) for contact in contacts],
        },
    )
    assert response.status_code == 201
    return response.json()


@pytest.mark.asyncio
async def test_end_requires_separate_manual_start_for_next_contact(
    api_context: tuple[AsyncClient, async_sessionmaker[AsyncSession]],
) -> None:
    """Ending a round leaves the teacher idle until another explicit start."""
    client, session_factory = api_context
    daily_list = await create_daily_list(client, session_factory)
    first_item, second_item = daily_list["items"]

    started = await client.post(
        f"/api/daily-lists/{daily_list['id']}/items/{first_item['id']}/rounds",
        json={"round_type": "ONSITE"},
    )
    assert started.status_code == 201
    assert started.json()["status"] == "ACTIVE"

    blocked = await client.post(
        f"/api/daily-lists/{daily_list['id']}/items/{second_item['id']}/rounds",
        json={"round_type": "ONSITE"},
    )
    assert blocked.status_code == 409
    assert blocked.json() == {
        "detail": "Teacher already has an active communication round"
    }

    ended = await client.post(
        f"/api/communication-rounds/{started.json()['id']}/end",
        json={"result": "CONNECTED"},
    )
    assert ended.status_code == 200
    assert ended.json()["status"] == "COMPLETED"
    assert ended.json()["result"] == "CONNECTED"

    refreshed = await client.get(f"/api/daily-lists/{daily_list['id']}")
    assert refreshed.status_code == 200
    refreshed_body = refreshed.json()
    assert [item["status"] for item in refreshed_body["items"]] == [
        "COMMUNICATED",
        "PENDING",
    ]
    assert all(item["active_round_id"] is None for item in refreshed_body["items"])
    assert refreshed_body["communicated_contact_count"] == 1
    assert refreshed_body["completed_round_count"] == 1

    second_started = await client.post(
        f"/api/daily-lists/{daily_list['id']}/items/{second_item['id']}/rounds",
        json={"round_type": "ONSITE"},
    )
    assert second_started.status_code == 201


@pytest.mark.asyncio
async def test_communicated_contact_can_be_started_again_without_reordering(
    api_context: tuple[AsyncClient, async_sessionmaker[AsyncSession]],
) -> None:
    """Repeat communication adds a round, not a list item or communicated person."""
    client, session_factory = api_context
    daily_list = await create_daily_list(client, session_factory)
    first_item = daily_list["items"][0]
    original_item_ids = [item["id"] for item in daily_list["items"]]

    first_round = await client.post(
        f"/api/daily-lists/{daily_list['id']}/items/{first_item['id']}/rounds",
        json={"round_type": "ONSITE"},
    )
    assert first_round.status_code == 201
    first_end = await client.post(
        f"/api/communication-rounds/{first_round.json()['id']}/end",
        json={"result": "CONNECTED"},
    )
    assert first_end.status_code == 200

    repeated_round = await client.post(
        f"/api/daily-lists/{daily_list['id']}/items/{first_item['id']}/rounds",
        json={"round_type": "ONSITE"},
    )
    assert repeated_round.status_code == 201
    assert repeated_round.json()["id"] != first_round.json()["id"]
    repeated_end = await client.post(
        f"/api/communication-rounds/{repeated_round.json()['id']}/end",
        json={"result": "CONNECTED"},
    )
    assert repeated_end.status_code == 200

    idempotent_end = await client.post(
        f"/api/communication-rounds/{repeated_round.json()['id']}/end",
        json={"result": "CONNECTED"},
    )
    assert idempotent_end.status_code == 200
    assert idempotent_end.json()["ended_at"] == repeated_end.json()["ended_at"]

    refreshed = (
        await client.get(f"/api/daily-lists/{daily_list['id']}")
    ).json()
    assert [item["id"] for item in refreshed["items"]] == original_item_ids
    assert refreshed["communicated_contact_count"] == 1
    assert refreshed["completed_round_count"] == 2
    assert refreshed["items"][0]["completed_round_count"] == 2
    assert refreshed["items"][0]["status"] == "COMMUNICATED"
