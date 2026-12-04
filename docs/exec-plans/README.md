# Execution Plans (`docs/exec-plans/`)

Structured, bite-sized plans for active and upcoming work. Historical plans from earlier builds live in `docs/superpowers/plans/`.

## Template

Create `YYYY-MM-DD-<short-slug>.md`:

```markdown
# <Title>

- **Status:** Draft | In progress | Done
- **Branch:** `<branch-name>`
- **Target version:** `X.Y` (Android `versionCode` N) — or `no app change`

## Goal
One or two plain-English sentences describing what improves for the lifter or repo.

## Scope (Both Apps)
- `domain/`: ...
- `app/`: ...
- `web/`: ...
- `docs/`: ...

## Verification Plan
- Exact tests, screenshots, and manual phone checks required before asking for `"publish"`.
```
