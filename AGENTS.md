# Grit (`powertracker`) — Agent Map

Grit is a private, offline lifting logbook with a rules-based coach. It ships as **two apps for one product**: Android (`app/`) and iPhone-first web PWA (`web/`), sharing one Kotlin Multiplatform domain (`domain/`).
Never rename the repo, Gradle modules, or `com.powertracker` (would orphan installed data).
Full working conventions and release steps live in [CLAUDE.md](CLAUDE.md).

## System of Record

- [CLAUDE.md](CLAUDE.md) — Owner rules, release procedure, version bumping, cloud quirks.
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) — Module layers, boundaries, and data flow.
- [docs/PLANS.md](docs/PLANS.md) — Active and completed plans index (`docs/exec-plans/` for new plans; `docs/superpowers/` is historical).
- [docs/QUALITY_SCORE.md](docs/QUALITY_SCORE.md) — Layer-by-layer quality grades, test counts, and known gaps.
- [docs/design/DESIGN.md](docs/design/DESIGN.md) — Visual tokens, typography, components, and rules for both apps.
- [docs/next-update.md](docs/next-update.md) — Running release notes, owner decisions, and open follow-ups.
- [docs/manual-checks.md](docs/manual-checks.md) — Full phone checklist (the 10 per-release checks live in [README.md](README.md)).

## Canonical Commands

**Kotlin / Android (from repo root):**
```sh
./gradlew :domain:syncWebDomain      # Required after any change in domain/
./gradlew :domain:checkWebDomain     # Fails if web/src/domain/generated/ is stale
./gradlew :domain:allTests           # Shared domain tests (JVM + JS/Node)
./gradlew :app:testDebugUnitTest     # Android unit + Robolectric + screenshot smoke tests
./gradlew :app:assembleRelease       # Unsigned release APK (for release only)
```

**Web (from `web/`, after `npm ci`):**
```sh
npm run lint                         # Architecture, mobile-native & hygiene checks
npm run typecheck                    # Strict TypeScript (tsc --noEmit)
npm test                             # Vitest unit tests
npm run build                        # Production Vite + PWA bundle
npx playwright test --trace off      # Full browser suite (iPhone 13 emulation)
npx playwright test --project=speed --no-deps --trace off  # Timing checks alone
```
Android-phone browser pass (`E2E_UA=android`) spec list is defined in `.github/workflows/tests.yml`.
Cloud sessions: Chromium is pre-installed; **never run `playwright install`**, and always pass `--trace off`.

## Golden Principles

1. **One product, two apps:** Consider both `app/` and `web/` for every feature, fix, and wording change; keep backup format and versions (`app/build.gradle.kts` + `web/package.json`) in sync.
2. **Domain is single source of truth:** Coach rules, maths, library data, and joint maps belong in `domain/`. Never edit `web/src/domain/generated/`, `docs/library/sources.md`, or `docs/library/joints.md` by hand.
3. **Only backups leave the phone:** Since 1.31 each app sends its log, encrypted on the phone with the lifter's recovery code, to `/api/backup/` on Grit's own Vercel project (`web/api/`), and nothing else. Android has the internet permission for that alone (HTTPS only); the web CSP still allows `'self'` only, and `web/src/cloud/api.ts` is the only web file allowed to call `fetch` for the network (`npm run lint`; the app's own sound files are the one other `fetch`). Add no other network call.
4. **Fix forward only:** Never roll the web app back below 1.17 (older copies misread newer logs).
5. **Preserve Back-button invariants:** All web history navigation goes through `web/src/ui/components/historyCloses.ts` (iPhone/iPad) and `closeRequests.ts` (Android).
6. **Respect the design system:** Use tokens from `DESIGN.md`; no raw hex, no retired volt green, no borders on cards, tap targets ≥ 48 dp/px, WCAG AA contrast enforced by tests, and honor reduced motion everywhere.
7. **No flaky retries or weakened checks:** If a test fails under load, diagnose the cause (e.g. await `dialogListening` / `menuListening`). Never relax timing limits, contrast tests, or lint rules.
8. **Plain English for the owner:** The owner is not a developer. Explain what changed, what was checked, and what was not. Never claim something works on a real phone unless it ran on one.

## Execution Lanes & Guardrails

- **Lanes:** `@build` for source changes, `@tests` for test verification, `@gardener` for stale docs & drift (`.agents/skills/verify/SKILL.md` and `.agents/skills/garden/SKILL.md`). Default `high` thinking; escalate only for deep bugs.
- **Ask before publishing or destructive actions:** Always work on a branch. Never `git push` or merge to `main` (live site deploys from `main`), never hand over a release APK, and never run `rm -rf`, drop data, or rewrite history without explicit owner approval ("publish" for releases).
- **Agent-first review:** Run checks, inspect `git diff` / `git status`, and confirm all staged files are intentional (never commit `local.properties`, keys, or `.env`) before reporting back.
