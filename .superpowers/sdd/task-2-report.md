# Task 2 Report: Project Membership Authorization, Collaboration, and Audit

## Implementation

- Added active project membership rows with `OWNER` and `MANAGER` roles, a unique project/user constraint, and active-membership indexes.
- Added append-only audit events for project creation, membership additions/removals, and the first project end transition.
- Secured project APIs with Task 1 sessions and CSRF protection for all state changes.
- Applied manager project visibility at SQL query time; unauthorized project access is indistinguishable from a missing project (`404`). System administrators can access all projects.
- Added member list/add/remove endpoints. Owners administer project memberships; system administrators can correct memberships. Owners cannot be removed by managers, and the final active owner is protected.
- Preserved idempotent project-end behavior, restricted to owners and system administrators.

## Files

- Modified: `server/app/models/__init__.py`, `server/app/models/auth.py`, `server/app/models/project.py`, `server/app/schemas/project.py`, `server/app/routes/projects.py`, `server/app/services/project_service.py`, `server/tests/test_projects_api.py`.
- Added: `server/app/models/project_membership.py`, `server/app/models/audit_event.py`, `server/app/services/audit_service.py`, `server/alembic/versions/0005_add_project_membership_and_audit.py`, `server/tests/test_project_authorization.py`.

## TDD evidence

### RED

Command:

```powershell
cd server; python -m pytest tests/test_projects_api.py tests/test_project_authorization.py -q
```

Result: `4 failed, 1 passed`. Expected missing behavior was observed: anonymous project listing returned `200`, outsider project access returned `200`, member routes were `404`, and audit models were missing.

### GREEN

Command:

```powershell
cd server; python -m pytest tests/test_projects_api.py tests/test_project_authorization.py -q
```

Result: `5 passed in 1.98s`.

Full server regression:

```powershell
cd server; python -m pytest -q
```

Result: `47 passed in 6.51s`.

## Migration verification

Used a fresh temporary SQLite database:

```powershell
alembic upgrade head
alembic check
alembic downgrade 0004_web_authentication
alembic current
```

Results: upgrade reached `0005_project_membership_audit (head)`; `alembic check` reported `No new upgrade operations detected`; downgrade reached `0004_web_authentication`.

## Self-review

- Confirmed all project visibility checks use membership joins in the SQL statement rather than fetch-then-check.
- Confirmed state changes require `require_csrf` before service execution.
- Confirmed each audited mutation adds the business change and audit event before one commit.
- Added and passed a regression test for eager member-user loading, avoiding async lazy-load failures in `GET /members` serialization.
- Independent review identified concurrent add/remove/end races. The service now handles unique-membership insert races, locks active owners during final-owner checks, and uses a conditional lifecycle update so only the first end transition records an audit event.
- Ran `git diff --check` with no whitespace errors.

## Concerns

- The current schema permits only one owner to be created through public APIs; the final-owner guard is nevertheless implemented defensively for data repaired or seeded with multiple owners.
- Audit records are immutable by application design: no update/delete API or service is exposed. Database-level append-only triggers are outside this task's stated requirements.

## Formal review fixes

No migration or schema change was necessary; the fixes are transaction and canonicalization changes in the service layer.

### RED

Command:

```powershell
cd server; python -m pytest tests/test_projects_api.py tests/test_project_authorization.py -q
```

Result: `2 failed, 8 passed`. The new casefold test returned `422` because member lookup used `.lower()` rather than the Task 1 canonical `normalize_username()`. The file-backed SQLite concurrent-owner-removal test returned `['removed', 'removed']`, demonstrating that ignored SQLite `SELECT FOR UPDATE` allowed the final owner to be deactivated.

### GREEN

Implemented a project-row no-op database write before each member add, removal, and lifecycle-end preflight. This starts a real SQLite write transaction (serializing separate sessions/processes) while retaining PostgreSQL row-write correctness. Added canonical casefold lookup and file-backed concurrency coverage for first-time add, owner removal, and ending.

Commands:

```powershell
cd server; python -m pytest tests/test_projects_api.py tests/test_project_authorization.py -q
cd server; python -m pytest -q
```

Results: `10 passed in 3.64s`; `52 passed in 9.09s`.

The full regression restoration also covers a 255-character project name, deterministic project-list ordering, and the successful `GET /api/projects/{id}` response contract. File-backed tests prove concurrent additions resolve as one `created` plus one `duplicate`, concurrent owner removals retain one active owner with the other result `forbidden`, and concurrent ends leave exactly one `PROJECT_ENDED` audit event.

Migration recheck on a fresh SQLite database: `alembic upgrade head`, `alembic check`, and downgrade to `0004_web_authentication` all succeeded; `alembic check` reported `No new upgrade operations detected`.

### Re-review fixes

#### RED

Command:

```powershell
cd server; python -m pytest tests/test_project_authorization.py -q
```

Result: `2 failed, 6 passed`. Instrumentation showed an outsider calling `remove_member` issued `UPDATE projects SET id=projects.id ...` before receiving `not_found`; the casefold add response returned the submitted alias `strasse` rather than the stored account username `straße`.

#### GREEN

Mutations now authorize project managers with the existing active-membership SQL path before serialization, acquire the cross-process project write lock only after authorization succeeds, and revalidate after that lock to close membership races. System administrators retain their explicit global correction path. The add-member route serializes `membership.user.username` after the service refreshes that relationship.

Commands:

```powershell
cd server; python -m pytest tests/test_projects_api.py tests/test_project_authorization.py -q
cd server; python -m pytest -q
```

Results: `11 passed in 3.87s`; `53 passed in 8.39s`. The file-backed concurrency tests remain green. No migration/schema change was required.
