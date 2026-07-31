# 当天沟通名单与重复沟通 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 交付一条可运行的“项目经理手工创建当天名单—老师按固定顺序沟通—结束后手工选择下一人—灰色联系人可再次沟通”的后端与 Android 纵向链路。

**Architecture:** FastAPI/SQLAlchemy 保存 `DailyCommunicationList`、`DailyCommunicationItem` 和 `CommunicationRound`，名单状态和统计由沟通轮次派生，不把“已沟通”做成不可逆任务状态。Android 使用纯 Kotlin reducer 管理唯一活动轮次、结束后打开名单和重复沟通，再由 Compose 渲染同一有序滚动列表。

**Tech Stack:** Python 3.11+、FastAPI、SQLAlchemy 2、Alembic、pytest；Kotlin、Jetpack Compose、JUnit 4、OkHttp/Gson。

**实施状态（2026-07-31）：** Task 1-4 已完成；Task 5 的设备 UUID API 客户端和 Task 6 的界面已完成并经过 RED/GREEN 验证。独立审查发现认证授权、项目成员关系、并发建单、Android Room/Repository 离线恢复仍是进入真实业务前的阻断项，因此本计划尚未全部完成，不能标记为可交付。

## Global Constraints

- 当天名单只能由项目经理按日期创建、增删、排序和分配；老师不能修改名单内容和顺序。
- 系统不自动生成后续任务或次日名单。
- 同一名单的项目、老师和联系人必须属于一致的业务范围。
- 同一老师同一时刻最多有一个活动现场沟通轮次。
- “结束沟通”立即结束并保存当前轮次；开始下一人是后续独立操作。
- 已沟通联系人灰色显示但允许再次沟通。
- 再次沟通创建新的 `CommunicationRound`，不得复制名单项或改变项目经理顺序。
- 已沟通人数按至少完成一轮的联系人去重；沟通轮次数按已完成轮次累计。
- 永久不增加基于音频或 AI 的联系人识别、自动换人或换人提醒。

---

### Task 1: 后端名单与沟通轮次领域模型

**Files:**
- Create: `server/app/models/daily_communication.py`
- Create: `server/app/models/communication_round.py`
- Create: `server/alembic/versions/0003_add_daily_communication_workflow.py`
- Modify: `server/app/models/__init__.py`
- Modify: `server/app/models/project.py`
- Modify: `server/app/models/teacher.py`
- Modify: `server/app/models/contact.py`
- Test: `server/tests/test_daily_communication_models.py`

**Interfaces:**
- Produces: `DailyCommunicationList`, `DailyCommunicationItem`, `CommunicationRound`, `CommunicationRoundStatus`, `CommunicationRoundType`.
- A list is unique by `(project_id, teacher_id, business_date)`.
- An item is unique by `(daily_list_id, contact_id)` and `(daily_list_id, position)`.

- [ ] **Step 1: Write the failing metadata and constraint tests**

```python
def test_daily_communication_tables_are_registered() -> None:
    assert {
        "daily_communication_lists",
        "daily_communication_items",
        "communication_rounds",
    }.issubset(Base.metadata.tables)

@pytest.mark.asyncio
async def test_daily_list_rejects_duplicate_contact_and_position() -> None:
    # Create one project, teacher, list and two contacts.
    # Assert duplicate contact and duplicate position each raise IntegrityError.
```

- [ ] **Step 2: Run the tests to verify RED**

Run: `cd server && python -m pytest tests/test_daily_communication_models.py -q`

Expected: FAIL because the new model modules do not exist.

- [ ] **Step 3: Implement the models and migration**

```python
class CommunicationRoundStatus(str, enum.Enum):
    ACTIVE = "ACTIVE"
    COMPLETED = "COMPLETED"

class CommunicationRoundType(str, enum.Enum):
    PHONE = "PHONE"
    SMS = "SMS"
    ONSITE = "ONSITE"
```

`DailyCommunicationList` stores `project_id`, `teacher_id`, `business_date`, `created_by`, `created_at`; `DailyCommunicationItem` stores `daily_list_id`, `contact_id`, `position`, `created_at`; `CommunicationRound` stores list/item/project/contact/teacher IDs, type, status, start/end timestamps, result and created time. Add a partial unique index that permits only one `ACTIVE` round per teacher.

- [ ] **Step 4: Run model and migration tests to verify GREEN**

Run: `cd server && python -m pytest tests/test_daily_communication_models.py tests/test_domain_models.py -q`

Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add server/app/models server/alembic/versions/0003_add_daily_communication_workflow.py server/tests/test_daily_communication_models.py
git commit -m "feat(server): add daily communication domain models"
```

### Task 2: 项目经理创建和读取当天名单 API

**Files:**
- Create: `server/app/schemas/daily_communication.py`
- Create: `server/app/services/daily_communication_service.py`
- Create: `server/app/routes/daily_communications.py`
- Modify: `server/app/main.py`
- Test: `server/tests/test_daily_communications_api.py`

**Interfaces:**
- Consumes: Task 1 models.
- Produces:
  - `POST /api/projects/{project_id}/daily-lists`
  - `GET /api/daily-lists/{list_id}`
  - `GET /api/teachers/{teacher_id}/daily-lists/{business_date}`

- [ ] **Step 1: Write failing API tests**

```python
payload = {
    "teacher_id": str(teacher.id),
    "business_date": "2026-07-31",
    "created_by": "项目经理王",
    "contact_ids": [str(contact_b.id), str(contact_a.id)],
}
response = await client.post(f"/api/projects/{project.id}/daily-lists", json=payload)
assert response.status_code == 201
assert [item["contact"]["name"] for item in response.json()["items"]] == ["B", "A"]
```

Also assert duplicate contacts return `422`, a contact from another project returns `409`, a missing teacher/contact returns `404`, and creating a second list for the same project/teacher/date returns `409`.

- [ ] **Step 2: Run tests to verify RED**

Run: `cd server && python -m pytest tests/test_daily_communications_api.py -q`

Expected: FAIL with route not found.

- [ ] **Step 3: Implement validation, service and routes**

The service loads project, teacher and all contacts in one transaction, validates membership, persists sequential `position` values from the request order, and returns items ordered by `position`. The response includes derived item state, completed round count, distinct communicated count and completed round count.

- [ ] **Step 4: Run API tests to verify GREEN**

Run: `cd server && python -m pytest tests/test_daily_communications_api.py -q`

Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add server/app/schemas/daily_communication.py server/app/services/daily_communication_service.py server/app/routes/daily_communications.py server/app/main.py server/tests/test_daily_communications_api.py
git commit -m "feat(server): add project-managed daily list API"
```

### Task 3: 手工开始、结束和再次沟通 API

**Files:**
- Modify: `server/app/schemas/daily_communication.py`
- Modify: `server/app/services/daily_communication_service.py`
- Modify: `server/app/routes/daily_communications.py`
- Test: `server/tests/test_communication_rounds_api.py`

**Interfaces:**
- Produces:
  - `POST /api/daily-lists/{list_id}/items/{item_id}/rounds`
  - `POST /api/communication-rounds/{round_id}/end`
- Starting consumes `{ "round_type": "ONSITE" }`.
- Ending consumes `{ "result": "CONNECTED" }`.

- [ ] **Step 1: Write failing round lifecycle tests**

```python
first = await client.post(f"/api/daily-lists/{list_id}/items/{item_id}/rounds", json={"round_type": "ONSITE"})
assert first.status_code == 201
blocked = await client.post(f"/api/daily-lists/{list_id}/items/{other_item_id}/rounds", json={"round_type": "ONSITE"})
assert blocked.status_code == 409
ended = await client.post(f"/api/communication-rounds/{first.json()['id']}/end", json={"result": "CONNECTED"})
assert ended.status_code == 200
repeat = await client.post(f"/api/daily-lists/{list_id}/items/{item_id}/rounds", json={"round_type": "ONSITE"})
assert repeat.status_code == 201
```

Assert ending does not start another round, ending twice is idempotent, list order remains unchanged, communicated count stays `1`, and completed round count becomes `2` after the repeated round is ended.

- [ ] **Step 2: Run tests to verify RED**

Run: `cd server && python -m pytest tests/test_communication_rounds_api.py -q`

Expected: FAIL with route not found.

- [ ] **Step 3: Implement explicit lifecycle operations**

`start_round` validates that the item belongs to the list and no teacher round is active. `end_round` only transitions `ACTIVE → COMPLETED`, records `ended_at` and result, and never creates another round. Integrity conflicts map to stable `409` responses.

- [ ] **Step 4: Run lifecycle and full server tests**

Run: `cd server && python -m pytest tests/test_communication_rounds_api.py -q`

Expected: PASS.

Run: `cd server && python -m pytest -q`

Expected: all server tests PASS.

- [ ] **Step 5: Commit**

```bash
git add server/app/schemas/daily_communication.py server/app/services/daily_communication_service.py server/app/routes/daily_communications.py server/tests/test_communication_rounds_api.py
git commit -m "feat(server): add manual communication round lifecycle"
```

### Task 4: Android 纯状态机和统计口径

**Files:**
- Create: `android/app/src/main/java/com/labours/communicaterecording/dailylist/DailyCommunicationModels.kt`
- Create: `android/app/src/main/java/com/labours/communicaterecording/dailylist/DailyCommunicationReducer.kt`
- Test: `android/app/src/test/java/com/labours/communicaterecording/dailylist/DailyCommunicationReducerTest.kt`

**Interfaces:**
- Produces: `DailyCommunicationUiState`, `DailyContactItem`, `DailyContactStatus`, `DailyCommunicationAction`, `reduceDailyCommunication`.

- [ ] **Step 1: Write failing reducer tests**

```kotlin
@Test fun endingCurrentRoundOpensListWithoutStartingNext() {
    val result = reduceDailyCommunication(activeState, EndCurrentRound)
    assertNull(result.activeContactId)
    assertTrue(result.isListOpen)
}

@Test fun repeatedCommunicationKeepsOrderAndDistinctCount() {
    val repeated = reduceDailyCommunication(completedState, StartContact("contact-1"))
    assertEquals(listOf("contact-1", "contact-2"), repeated.items.map { it.id })
    assertEquals(1, repeated.communicatedContactCount)
}
```

Also test that a start is blocked while another round is active, completed items remain startable, and round count increments only when a round ends.

- [ ] **Step 2: Run tests to verify RED**

Run: `cd android && .\gradlew.bat testDebugUnitTest --tests "*DailyCommunicationReducerTest" --console=plain`

Expected: compilation FAIL because the reducer does not exist.

- [ ] **Step 3: Implement immutable reducer**

The reducer preserves list order, maps zero completed rounds to `PENDING`, an active item to `ACTIVE`, and one or more completed rounds with no active round to `COMMUNICATED`. `EndCurrentRound` clears the active contact and opens the list; only `StartContact` creates the next active state.

- [ ] **Step 4: Run reducer tests to verify GREEN**

Run: `cd android && .\gradlew.bat testDebugUnitTest --tests "*DailyCommunicationReducerTest" --console=plain`

Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add android/app/src/main/java/com/labours/communicaterecording/dailylist android/app/src/test/java/com/labours/communicaterecording/dailylist
git commit -m "feat(android): add manual daily communication state machine"
```

### Task 5: Android API client and repository

**Files:**
- Create: `android/app/src/main/java/com/labours/communicaterecording/dailylist/DailyCommunicationApi.kt`
- Create: `android/app/src/main/java/com/labours/communicaterecording/dailylist/DailyCommunicationRepository.kt`
- Test: `android/app/src/test/java/com/labours/communicaterecording/dailylist/DailyCommunicationApiTest.kt`

**Interfaces:**
- Consumes: Task 2 and Task 3 JSON contracts.
- Produces: `getDailyList`, `startRound`, `endRound`.

- [ ] **Step 1: Write failing MockWebServer tests**

```kotlin
@Test fun parsesOrderedListAndRepeatCounts() {
    server.enqueue(MockResponse().setBody(dailyListJson))
    val list = api.getDailyList("teacher-1", "2026-07-31")
    assertEquals(listOf("王五", "周姐"), list.items.map { it.name })
    assertEquals(1, list.items.first().completedRoundCount)
}
```

Verify request paths and bodies for start/end operations and non-2xx mapping to a typed exception.

- [ ] **Step 2: Run tests to verify RED**

Run: `cd android && .\gradlew.bat testDebugUnitTest --tests "*DailyCommunicationApiTest" --console=plain`

Expected: compilation FAIL because the API client does not exist.

- [ ] **Step 3: Implement OkHttp/Gson client and repository**

Use the existing upload connection settings for base URL resolution. Keep transport DTOs private to the API file and map them to Task 4 domain types so UI state does not depend on JSON shapes.

- [ ] **Step 4: Run API and reducer tests**

Run: `cd android && .\gradlew.bat testDebugUnitTest --tests "*dailylist*" --console=plain`

Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add android/app/src/main/java/com/labours/communicaterecording/dailylist android/app/src/test/java/com/labours/communicaterecording/dailylist
git commit -m "feat(android): connect daily list workflow API"
```

### Task 6: Android 当天名单界面

**Files:**
- Create: `android/app/src/main/java/com/labours/communicaterecording/dailylist/DailyCommunicationScreen.kt`
- Modify: `android/app/src/main/java/com/labours/communicaterecording/MainActivity.kt`
- Modify: `android/app/src/main/res/values/strings.xml`
- Test: `android/app/src/test/java/com/labours/communicaterecording/dailylist/DailyCommunicationPresentationTest.kt`

**Interfaces:**
- Consumes: Task 4 state and actions.
- Produces: one scrollable ordered list and explicit current-round controls.

- [ ] **Step 1: Write failing presentation tests**

```kotlin
@Test fun communicatedItemUsesRepeatLabelButRemainsEnabled() {
    val presentation = presentDailyContact(communicatedItem)
    assertEquals("再次沟通", presentation.actionLabel)
    assertTrue(presentation.enabled)
    assertTrue(presentation.isMuted)
}
```

Also assert pending uses “开始沟通”, active uses “正在沟通”, and summary separates distinct communicated contacts from total completed rounds.

- [ ] **Step 2: Run tests to verify RED**

Run: `cd android && .\gradlew.bat testDebugUnitTest --tests "*DailyCommunicationPresentationTest" --console=plain`

Expected: compilation FAIL because presentation mapping does not exist.

- [ ] **Step 3: Implement Compose screen**

Render `LazyColumn` in immutable project-manager order. Use normal styling for pending, highlighted styling for active, and gray-but-clickable styling with “再次沟通” plus “已沟通 N 次” for communicated contacts. The active header has a dedicated “结束沟通” button; ending opens the list and scrolls near the next pending contact without triggering its action.

- [ ] **Step 4: Replace the technical folder screen as the default home**

Keep recording-folder configuration accessible through an administrator/settings action, but make the teacher’s default surface the daily communication screen.

- [ ] **Step 5: Run Android tests and build**

Run: `cd android && .\gradlew.bat testDebugUnitTest assembleDebug --console=plain`

Expected: BUILD SUCCESSFUL.

- [ ] **Step 6: Commit**

```bash
git add android/app/src/main/java/com/labours/communicaterecording/MainActivity.kt android/app/src/main/java/com/labours/communicaterecording/dailylist android/app/src/main/res/values/strings.xml android/app/src/test/java/com/labours/communicaterecording/dailylist
git commit -m "feat(android): show repeatable ordered daily list"
```

### Task 7: 契约、迁移和端到端验收

**Files:**
- Modify: `server/tests/test_domain_models.py`
- Modify: `server/tests/test_projects_api.py`
- Modify: `docs/PROJECT_STATUS_AND_ROADMAP.md`
- Modify: `server/README.md`
- Modify: `android/README.md`

**Interfaces:**
- Consumes: all previous tasks.
- Produces: reproducible verification commands and current implementation status.

- [ ] **Step 1: Add contract regression assertions**

Assert OpenAPI contains all daily-list and round endpoints and never exposes an automatic follow-up creation endpoint. Assert Alembic upgrade from `0002` to `0003` creates the three new tables.

- [ ] **Step 2: Run complete verification**

Run: `cd server && python -m pytest -q`

Expected: all server tests PASS.

Run: `cd android && .\gradlew.bat testDebugUnitTest assembleDebug --console=plain`

Expected: BUILD SUCCESSFUL.

Run: `git diff --check`

Expected: no errors.

- [ ] **Step 3: Update status and operator documentation**

Document the implemented API sequence:

```text
项目经理创建名单
→ 老师 GET 当天名单
→ POST item/rounds 开始
→ POST communication-rounds/{id}/end 结束
→ GET 当天名单刷新状态和统计
```

State explicitly that future lists remain project-manager-created and that gray completed contacts are repeatable.

- [ ] **Step 4: Final commit**

```bash
git add server android docs/PROJECT_STATUS_AND_ROADMAP.md
git commit -m "docs: record daily communication workflow verification"
```
