---
name: garden
description: Repository gardening workflow tailored to Grit (powertracker). Detects stale documentation, outdated plans, and drift from AGENTS.md, CLAUDE.md, and DESIGN.md, fixing each finding in its own small, reviewable change.
---
# Grit Garden (Docs & Drift Maintenance)

Keep Grit's documentation and agent harness aligned with the shipped Android and web apps.

## Guardrails

- Never push or merge to `main`, never run `rm -rf` without asking.
- Never edit generated files by hand (`web/src/domain/generated/`, `docs/library/sources.md`, `docs/library/joints.md`).
- Keep `docs/superpowers/` untouched (historical record).
- Make small, focused edits; do not mix unrelated code refactors with doc fixes.

## Checklist

1. **Command & CI parity:** Verify `AGENTS.md`, `CLAUDE.md`, `README.md`, and `web/README.md` match `.github/workflows/tests.yml` and `web/package.json`.
2. **Version & release notes:** Confirm `app/build.gradle.kts` (`versionName`/`versionCode`), `web/package.json` (`version`), `README.md` item 10, `docs/next-update.md`, and `docs/PLANS.md` agree.
3. **Size hygiene:** Keep `docs/next-update.md` focused on recent releases and active follow-ups; move older release history to `docs/archive/` while preserving the "fix forward" rule pointer.
4. **Architecture & quality:** Verify `docs/ARCHITECTURE.md` and `docs/QUALITY_SCORE.md` match actual modules, test counts, and known gaps.
5. **Design system & mobile-native drift:** Run `npm run lint` in `web/` and spot-check `docs/design/DESIGN.md` against current tokens and components.
6. **Verify:** Run static/unit checks before reporting findings in plain English.
