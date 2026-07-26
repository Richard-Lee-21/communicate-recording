# First Batch Stabilization Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make the existing resumable-upload path safer and verifiably correct without expanding this batch into authentication, product UI, or deployment work.

**Architecture:** Preserve the current Android `UploadTaskProcessor` → HTTP API → FastAPI service flow. Correct exception classification at the Android reconciliation boundary, enable SQLite foreign-key enforcement at the SQLAlchemy connection boundary, and lock the existing protocol down with focused unit/integration tests. Documentation is updated only after executable verification establishes the final counts and build state.

**Tech Stack:** Kotlin, coroutines, OkHttp 5.3.0, MockWebServer 5.3.0, JUnit 4, Python 3.11+, FastAPI, SQLAlchemy async, SQLite, Alembic, pytest, PowerShell, Git.

## Global Constraints

- Work only in `D:\GIthub\communicate-recording-worktrees\first-batch-stabilization` on branch `codex/first-batch-stabilization`.
- Preserve the current two server upload statuses (`PENDING`, `COMPLETED`); do not add lifecycle states in this batch.
- Do not implement authentication, project-management UI, connection-settings UI, certificate pinning, Worker self-rescheduling, multi-node locking, production deployment, or device testing in this batch.
- Do not modify `docs/PROJECT_AUDIT_REPORT_2026-07-26.md`; it is an immutable audit input.
- Use test-driven development for each behavior change: add the smallest failing test, run it and confirm the intended failure, implement the smallest fix, then rerun the focused and surrounding suites.
- Keep environment configuration process-local. Do not change machine-level `JAVA_HOME`, `PATH`, or Android SDK settings.
- Use `apply_patch` for source and documentation edits. Preserve unrelated user changes.
- Commit after each task only when its focused verification passes.

---

## Task 1: Correct Android Offset-Reconciliation Failure Classification

**Files:**

- Modify: `android/app/src/test/java/com/labours/communicaterecording/uploadqueue/UploadTaskProcessorTest.kt`
- Modify: `android/app/src/main/java/com/labours/communicaterecording/uploadqueue/UploadTaskProcessor.kt`

### 1.1 Add failing regression coverage

- [ ] In `UploadTaskProcessorTest.FakeResumableUploadApi`, add one-shot failure controls and accepted-chunk recording:

```kotlin
var statusExceptionAfterOffsetMismatch: Exception? = null
val uploadedChunkSizes = mutableListOf<Int>()

override suspend fun getStatus(baseUrl: String, uploadId: String): UploadSessionResponse {
    statusExceptionAfterOffsetMismatch?.let {
        statusExceptionAfterOffsetMismatch = null
        throw it
    }
    return sessions[uploadId] ?: throw UploadApiException(
        statusCode = 404,
        message = "Not found",
        isRetryable = false,
    )
}
```

- [ ] Record `data.size` in `uploadChunk` only when a chunk is accepted; do not record the synthetic offset-mismatch request.

- [ ] Add `offset mismatch followed by transient status failure schedules retry`:

```kotlin
fakeApi.simulateOffsetMismatchOnFirstChunk = true
fakeApi.offsetMismatchExpectedOffset = 1_048_576L
fakeApi.statusExceptionAfterOffsetMismatch = UploadApiException(
    statusCode = 503,
    message = "Server error",
    isRetryable = true,
)

val result = processor.process(task.id)

assertEquals(ProcessResult.RETRY_SCHEDULED, result)
val stored = repository.getById(task.id)!!
assertEquals(UploadTaskStatus.RETRY_WAIT, stored.status)
assertEquals("Server error", stored.lastError)
```

- [ ] Add `final short chunk uses remaining byte count` with total size `1_048_576L + 17L`; assert the task completes and `uploadedChunkSizes == listOf(1_048_576, 17)`.

### 1.2 Prove the regression is real

- [ ] Run the focused processor tests:

```powershell
$java = Get-ChildItem "$env:LOCALAPPDATA\Programs\Microsoft" -Recurse -Filter java.exe -File |
    Select-Object -First 1
if ($null -eq $java) { throw "JDK not found under LOCALAPPDATA\Programs\Microsoft" }
$env:JAVA_HOME = Split-Path -Parent (Split-Path -Parent $java.FullName)
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
$env:ANDROID_HOME = Join-Path $env:LOCALAPPDATA "Android\Sdk"
.\android\gradlew.bat -p .\android testDebugUnitTest `
    --tests com.labours.communicaterecording.uploadqueue.UploadTaskProcessorTest
```

- [ ] Confirm the transient-status test fails because the current nested catch classifies the original non-retryable `409` instead of the later retryable `503`. Confirm the short-final-chunk test passes or fails independently; it is a boundary contract test, not permission to change chunk sizing without evidence.

### 1.3 Implement the smallest exception-boundary fix

- [ ] In the `UploadApiException` branch for `409`/`expectedOffset`, separate status retrieval from response validation and stream repositioning.

- [ ] Apply these exact classifications:

```kotlin
val reconciled = try {
    api.getStatus(task.baseUrl, uploadId)
} catch (statusEx: CancellationException) {
    throw statusEx
} catch (statusEx: UploadApiException) {
    return handleApiException(task, statusEx, now())
} catch (statusEx: IOException) {
    return scheduleRetry(task, "Network error", now())
} catch (statusEx: Exception) {
    return failPermanently(
        task,
        "Failed to query session during reconciliation",
        now(),
    )
}
```

- [ ] Validate the reconciled session in its own block. Preserve the current identity, total-size, hash, and status checks. If validation throws an unexpected non-cancellation exception, permanently fail with `Invalid session during reconciliation`.

- [ ] If the reconciled session is already complete, mark the local task complete using the existing completion path.

- [ ] Reject a server offset outside `0..task.totalSize` using the existing permanent-failure mechanism.

- [ ] Reopen and skip the content stream in a separate block. Propagate cancellation; permanently fail other exceptions with `Content inaccessible or truncated`.

- [ ] Do not route any exception raised while reconciling back through `handleApiException(task, original409, ...)`.

### 1.4 Verify and commit

- [ ] Rerun the focused test command and confirm all `UploadTaskProcessorTest` cases pass.

- [ ] Run the complete Android unit suite:

```powershell
.\android\gradlew.bat -p .\android testDebugUnitTest
```

- [ ] Inspect `git diff --check` and the Task 1 diff.

- [ ] Commit:

```powershell
git add android/app/src/main/java/com/labours/communicaterecording/uploadqueue/UploadTaskProcessor.kt `
        android/app/src/test/java/com/labours/communicaterecording/uploadqueue/UploadTaskProcessorTest.kt
git commit -m "fix(android): retry transient offset reconciliation failures"
```

---

## Task 2: Lock the Android HTTP Wire Contract

**Files:**

- Modify: `android/app/build.gradle.kts`
- Modify: `android/app/src/test/java/com/labours/communicaterecording/network/OkHttpResumableUploadApiTest.kt`

### 2.1 Add failing MockWebServer contract tests

- [ ] Extend `OkHttpResumableUploadApiTest` with `MockWebServer`, started in `@Before` and closed in `@After`:

```kotlin
private lateinit var server: MockWebServer
private lateinit var api: OkHttpResumableUploadApi

@Before
fun setUp() {
    server = MockWebServer()
    server.start()
    api = OkHttpResumableUploadApi()
}

@After
fun tearDown() {
    server.close()
}
```

- [ ] Use the OkHttp 5.3.0 `mockwebserver3` API:

```kotlin
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
```

- [ ] Add `resumable calls use expected paths methods headers and bodies`. Enqueue four valid JSON responses and call, in order:

  1. `createOrResume`
  2. `getStatus`
  3. `uploadChunk`
  4. `complete`

- [ ] Assert the four recorded requests exactly:

| Call | Method | Target | Required payload |
|---|---|---|---|
| Create/resume | `POST` | `/api/uploads/create-or-resume` | JSON contains `device_id`, `idempotency_key`, `content_sha256`, `total_size`, `original_filename`, and `content_type`; `Content-Type` begins with `application/json` |
| Status | `GET` | `/api/uploads/upload-1` | no request body |
| Chunk | `PUT` | `/api/uploads/upload-1/chunks` | `Upload-Offset: 0`; body equals the supplied binary bytes |
| Complete | `POST` | `/api/uploads/upload-1/complete` | empty body |

- [ ] Add `HTTP status retryability matches upload policy`. For each status in `408, 429, 500, 503`, enqueue an error response, invoke `getStatus`, catch `UploadApiException`, and assert `isRetryable == true`. Repeat for `400, 404` and assert `false`.

- [ ] Add `missing HTTP status is retryable` and assert `UploadApiException.computeRetryable(null)`.

- [ ] Run:

```powershell
.\android\gradlew.bat -p .\android testDebugUnitTest `
    --tests com.labours.communicaterecording.network.OkHttpResumableUploadApiTest
```

- [ ] Confirm compilation fails specifically because `mockwebserver3` is not yet on the test classpath.

### 2.2 Add the test dependency and make the contract pass

- [ ] Add the version-aligned dependency:

```kotlin
testImplementation("com.squareup.okhttp3:mockwebserver3:5.3.0")
```

- [ ] Construct responses with `MockResponse(code = 200, body = responseJson)` and use `server.url("/")` as the base URL.

- [ ] Parse recorded create JSON with Gson rather than comparing property order.

- [ ] Compare binary chunk content through the recorded request body bytes.

- [ ] Do not modify production networking code unless a wire-contract assertion exposes a real mismatch. If production code changes, add a dedicated failing assertion that demonstrates the mismatch before editing it.

### 2.3 Verify and commit

- [ ] Rerun the focused network test and the complete Android unit suite.

- [ ] Run `git diff --check` and inspect dependency/version consistency.

- [ ] Commit:

```powershell
git add android/app/build.gradle.kts `
        android/app/src/test/java/com/labours/communicaterecording/network/OkHttpResumableUploadApiTest.kt
git commit -m "test(android): lock resumable upload HTTP contract"
```

---

## Task 3: Enforce SQLite Foreign Keys on Every Application Connection

**Files:**

- Modify: `server/app/database.py`
- Modify: `server/tests/test_domain_models.py`
- Modify: `server/tests/test_uploads_api.py`

### 3.1 Make tests use the application engine factory

- [ ] Replace direct test calls to `create_async_engine(...)` in `test_domain_models.py` and the `test_uploads_api.py` database fixture with `build_engine(...)` imported from `app.database`.

- [ ] Preserve `async_sessionmaker`, `expire_on_commit=False`, fixture cleanup, and the existing temporary database locations.

### 3.2 Add a failing foreign-key test

- [ ] In `test_domain_models.py`, add a test that builds an in-memory SQLite engine through `build_engine`, then asserts:

```python
async with engine.connect() as connection:
    enabled = await connection.scalar(text("PRAGMA foreign_keys"))
assert enabled == 1
```

- [ ] In the same test, create the metadata and attempt to insert a `Contact` whose `project_id` is a fresh UUID with no matching `Project`. Assert `session.commit()` raises `sqlalchemy.exc.IntegrityError`, then roll back and dispose the engine in `finally`.

- [ ] Run:

```powershell
Set-Location .\server
python -m pytest tests/test_domain_models.py -q
Set-Location ..
```

- [ ] Confirm failure is `PRAGMA foreign_keys` returning `0` before the production fix.

### 3.3 Enable the pragma in the engine factory

- [ ] In `server/app/database.py`, create the async engine in a local variable. For SQLite URLs only, register this listener on `async_engine.sync_engine`:

```python
from sqlalchemy import event

@event.listens_for(async_engine.sync_engine, "connect")
def _enable_sqlite_foreign_keys(
    dbapi_connection: object,
    _connection_record: object,
) -> None:
    cursor = dbapi_connection.cursor()
    try:
        cursor.execute("PRAGMA foreign_keys=ON")
    finally:
        cursor.close()
```

- [ ] Keep the existing SQLite `check_same_thread=False` behavior and return the configured engine.

- [ ] Do not execute the pragma through an async session or only at schema-creation time; it must run for every new DBAPI connection.

### 3.4 Verify and commit

- [ ] Rerun `tests/test_domain_models.py`.

- [ ] Run the full server suite:

```powershell
Set-Location .\server
python -m pytest -q
Set-Location ..
```

- [ ] Run `git diff --check` and inspect that the listener is SQLite-only.

- [ ] Commit:

```powershell
git add server/app/database.py server/tests/test_domain_models.py server/tests/test_uploads_api.py
git commit -m "fix(server): enforce SQLite foreign keys"
```

---

## Task 4: Strengthen Server Upload and Migration Contracts

**Files:**

- Modify: `server/tests/test_uploads_api.py`

### 4.1 Add GET-session success coverage

- [ ] Add a test that creates an upload session through `POST /api/uploads/create-or-resume`, then requests `GET /api/uploads/{upload_id}`.

- [ ] Assert `200`, the same upload ID, `status == "PENDING"`, `received_bytes == 0`, and all immutable identity fields equal the create request.

- [ ] Run only this test by node ID and confirm it passes against the current implementation. This is a characterization test; no production change is expected.

### 4.2 Turn the sequential-chunk test into an end-to-end byte-integrity test

- [ ] Define:

```python
file_content = (b"A" * 30) + (b"B" * 30)
content_sha256 = hashlib.sha256(file_content).hexdigest()
```

- [ ] Create the session with `total_size == len(file_content)` and the real hash.

- [ ] Upload the two 30-byte chunks at offsets `0` and `30`, call the complete endpoint, assert `status == "COMPLETED"`, and assert the stored file at `<storage_dir>/<upload_id>.bin` equals `file_content`.

- [ ] Run this test by node ID and confirm it passes.

### 4.3 Exercise the deterministic IntegrityError race fallback

- [ ] Import `AsyncMock`, `MagicMock`, `IntegrityError`, `UploadSessionCreate`, and `create_or_resume_session`.

- [ ] Build a `MagicMock(spec=AsyncSession)` whose behavior is:

  - `get` returns an existing `Device`;
  - first `execute(...).scalar_one_or_none()` returns `None`;
  - `commit` raises `IntegrityError("insert", {}, Exception("duplicate"))`;
  - `rollback` succeeds;
  - second `execute(...).scalar_one_or_none()` returns a concurrent matching `UploadSession`.

- [ ] Call `create_or_resume_session` directly with a fixed request and settings object.

- [ ] Assert the returned object is the concurrent session, `created is False`, `rollback` was awaited once, and `execute` was awaited twice.

- [ ] Run only this test. It must pass without relying on nondeterministic concurrent SQLite scheduling.

### 4.4 Add an Alembic drift assertion

- [ ] In the existing migration round-trip test, retain upgrade → downgrade to `0001` → upgrade.

- [ ] After the final upgrade, call:

```python
command.check(config)
```

- [ ] Run the migration test by node ID and confirm Alembic reports no new upgrade operations.

### 4.5 Verify and commit

- [ ] Run:

```powershell
Set-Location .\server
python -m pytest tests/test_uploads_api.py -q
python -m pytest -q
Set-Location ..
```

- [ ] Run `git diff --check` and inspect all test doubles for correct async/sync method types.

- [ ] Commit:

```powershell
git add server/tests/test_uploads_api.py
git commit -m "test(server): strengthen upload and migration contracts"
```

---

## Task 5: Correct Project Documentation Boundaries

**Files:**

- Modify: `android/README.md`
- Modify: `server/README.md`
- Modify: `docs/PROJECT_STATUS_AND_ROADMAP.md`
- Modify: `docs/plans/2026-07-25-mvp-implementation.md`

### 5.1 Correct setup and upload-boundary documentation

- [ ] In `android/README.md`, describe the final chunk as `min(chunkSize, totalSize - confirmedOffset)` and state that a short final chunk is valid.

- [ ] Replace any machine-specific Java or SDK path with prerequisite wording: JDK 17, Android SDK, and either standard environment variables or `local.properties`.

- [ ] In `server/README.md`, state that the current process-local upload lock supports one server process on one node. Explicitly state that multi-worker or multi-node deployment requires a shared/distributed locking design.

- [ ] Keep commands executable from the documented directory and distinguish development SQLite use from production deployment requirements.

### 5.2 Make status documents distinguish code from usable product flow

- [ ] In `docs/PROJECT_STATUS_AND_ROADMAP.md`, describe the current state as core components implemented and tested, while the product entry path and authentication/ownership boundary remain incomplete.

- [ ] Correct URI wording: the task record retains the content URI to support resume; error messages and logs must not include the full URI.

- [ ] Keep authentication, project/connection configuration UI, and production hardening as future work. Do not imply that the first stabilization batch completes them.

- [ ] Do not write final test counts yet. Reserve exact counts and build results for Task 6 after fresh verification.

- [ ] Add a prominent notice at the top of `docs/plans/2026-07-25-mvp-implementation.md`: it is a goal/vision document and not a statement of current implementation; `PROJECT_STATUS_AND_ROADMAP.md` is the authoritative current-status document.

### 5.3 Verify and commit

- [ ] Search the four edited files for personal absolute paths, contradictory completion claims, and claims that authentication is already implemented.

- [ ] Confirm `docs/PROJECT_AUDIT_REPORT_2026-07-26.md` has no diff.

- [ ] Run `git diff --check`.

- [ ] Commit:

```powershell
git add android/README.md server/README.md `
        docs/PROJECT_STATUS_AND_ROADMAP.md docs/plans/2026-07-25-mvp-implementation.md
git commit -m "docs: align project status with verified implementation"
```

---

## Task 6: Run Final Verification and Record Evidence

**Files:**

- Modify after verification: `docs/PROJECT_STATUS_AND_ROADMAP.md`

### 6.1 Prepare local toolchains without changing the machine

- [ ] From the worktree root, select the installed JDK and set environment variables for this PowerShell process:

```powershell
$java = Get-ChildItem "$env:LOCALAPPDATA\Programs\Microsoft" -Recurse -Filter java.exe -File |
    Select-Object -First 1
if ($null -eq $java) { throw "JDK not found under LOCALAPPDATA\Programs\Microsoft" }
$env:JAVA_HOME = Split-Path -Parent (Split-Path -Parent $java.FullName)
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
$env:ANDROID_HOME = Join-Path $env:LOCALAPPDATA "Android\Sdk"
```

- [ ] If `android/local.properties` is absent, create it from the existing local Android SDK location without committing it. Confirm it is ignored before continuing.

- [ ] If `server/.venv` is absent, create it and install the declared development dependencies:

```powershell
python -m venv .\server\.venv
.\server\.venv\Scripts\python.exe -m pip install -e ".\server[dev]"
```

### 6.2 Run the complete Android verification matrix

- [ ] Run:

```powershell
.\android\gradlew.bat -p .\android testDebugUnitTest
.\android\gradlew.bat -p .\android assembleDebug
.\android\gradlew.bat -p .\android assembleRelease
.\android\gradlew.bat -p .\android lintDebug
```

- [ ] Confirm every command exits `0`. Inspect the generated unit-test XML and record the exact tests, failures, errors, and skipped counts. The planned additions predict 141 tests, but the XML result is authoritative.

### 6.3 Run the complete server verification matrix

- [ ] Run:

```powershell
Set-Location .\server
.\.venv\Scripts\python.exe -m pytest -q
.\.venv\Scripts\python.exe -m alembic current
.\.venv\Scripts\python.exe -m alembic check
Set-Location ..
```

- [ ] Confirm every command exits `0`, pytest reports the exact passing count, the current revision is the single head, and Alembic reports no new upgrade operations. The planned additions predict 28 passing tests, but command output is authoritative.

### 6.4 Run repository hygiene checks

- [ ] Run:

```powershell
git diff --check
git status --short
git log --oneline --decorate -8
```

- [ ] Search tracked files for common committed-secret assignments without printing environment variables or credential values:

```powershell
git grep -n -I -E `
    '(api[_-]?key|secret|token|password)[[:space:]]*[:=][[:space:]]*["''][A-Za-z0-9_./+=-]{16,}["'']' `
    -- ':!docs/PROJECT_AUDIT_REPORT_2026-07-26.md'
```

- [ ] Investigate every match. Documentation examples must be clearly fake; production credentials or plausible secrets block completion.

### 6.5 Record only observed evidence

- [ ] Update `docs/PROJECT_STATUS_AND_ROADMAP.md` with:

  - exact Android unit-test totals from XML;
  - exact server pytest total;
  - successful `assembleDebug`, `assembleRelease`, and `lintDebug` results;
  - successful Alembic current/check results;
  - verification date `2026-07-26`;
  - explicit exclusions: no real-device test and no production deployment performed.

- [ ] Run `git diff --check` and reread every updated evidence statement against the command output.

- [ ] Commit:

```powershell
git add docs/PROJECT_STATUS_AND_ROADMAP.md
git commit -m "docs: record first stabilization verification"
```

### 6.6 Final clean-state proof

- [ ] Rerun:

```powershell
git status --short
git log --oneline --decorate -8
```

- [ ] Confirm the worktree is clean and all six task commits are present after the design and plan commits.

- [ ] Report the exact verification results, changed behavior, remaining non-goals, branch name, worktree path, and commit list. Do not claim the broader MVP is complete.

---

## Plan Completion Criteria

- The offset-mismatch reconciliation path classifies the exception that actually ended reconciliation.
- Android protocol tests inspect real HTTP methods, targets, headers, JSON, and binary bodies.
- Every SQLite connection created by the application engine factory enables foreign keys.
- Server tests cover GET success, multi-chunk final bytes, deterministic uniqueness-race recovery, and Alembic drift.
- Documentation clearly separates implemented components from incomplete product entry/authentication work.
- Full Android, server, migration, diff, and secret checks pass with recorded evidence.
- The branch ends clean, and the independent audit report remains byte-for-byte unchanged.
