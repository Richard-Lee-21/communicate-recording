# Task 4: Project Overview and Collaboration UI

## Scope completed

- Added authenticated TanStack Query project and membership hooks using the provider-owned `apiRequest` function.
- Added project overview, create-project dialog, project workspace, and member-management panel.
- Added `/projects` and `/projects/:projectId` routes, with a QueryClient boundary that also supports existing App-level tests.
- Project workspace exposes only Project Members as active; all other approved areas are visibly labelled `后续批次` and rendered as non-interactive text.
- Added the honest progress placeholder: `今日进度将在名单批次接入`.
- Added coverage for project list/zero state/create/retry error/navigation and owner-vs-manager member controls, CSRF mutations, and API errors.

## TDD record

- RED: `cd web && npm test -- src/projects/ProjectOverviewPage.test.tsx src/projects/ProjectMembersPanel.test.tsx` failed because the new component modules did not yet exist.
- GREEN: after implementation, the focused tests passed: 2 files, 7 tests.

## Verification

- `cd web && npm test` — passed: 6 files, 27 tests.
- `cd web && npm run build` — passed: TypeScript build and Vite production bundle.
- `git diff --check` — passed with no whitespace errors.

## Self-review

- All API mutations use the AuthProvider-owned request function with `csrf: true`; no extra API client or CSRF state is created.
- Fresh query/mutation errors render as `role="alert"` while prior query data stays mounted.
- Per-mutation pending state disables only that mutation's form/button set.
- Create UI accepts a trimmed project name with a 1–55 non-whitespace character client rule. The current server validation permits up to 255 characters; the stricter 55-character rule is intentionally client-side per this task brief.

## Changed files

- `web/src/app/App.tsx`
- `web/src/auth/AuthProvider.test.tsx`
- `web/src/styles/global.css`
- `web/src/projects/projectApi.ts`
- `web/src/projects/ProjectOverviewPage.tsx`
- `web/src/projects/CreateProjectDialog.tsx`
- `web/src/projects/ProjectWorkspacePage.tsx`
- `web/src/projects/ProjectMembersPanel.tsx`
- `web/src/projects/ProjectOverviewPage.test.tsx`
- `web/src/projects/ProjectMembersPanel.test.tsx`

## Review fixes

### RED

- Added project-dialog cases for whitespace-only, 255-character, and 256-character names plus Escape, focus return, and Tab trapping. The focused run failed as expected because validation still capped names at 55 and no keyboard/focus behavior existed.
- Added route-level 404, member mutation 403/404/409/422, and project-mutation 401 redirect/detail cases. The 401 test initially failed because the ApiClient's global unauthorised handler cleared protected state without preserving detail at login.

### GREEN

- Project dialog now accepts 1–255 trimmed non-whitespace characters, has `maxLength=255`, reports 1–255 validation, closes on Escape, traps Tab within its controls, and restores focus to its opener.
- ApiClient sends both 401 detail and request path to AuthProvider. Non-auth API 401 detail is retained as a login alert before the session and query cache are cleared; `/api/auth/me` and login 401s do not create a duplicate global alert.
- Workspace 404 and member 403/404/409/422 details render in accessible alerts; cached members remain mounted on mutation errors.
- Removed the duplicate production QueryClientProvider from App; `main.tsx` is the single production boundary. App-oriented tests now provide their own QueryClientProvider.
- Updated the bootstrap recovery fixture with the required incidental project-list response.

### Verification

- `cd web && npm test` — 8 files, 36 tests passed.
- `cd web && npm run build` — passed.
