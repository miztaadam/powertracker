# Grit Quality Score

Current quality assessment per layer. Updated via `/garden` or after major releases.

## Rubric

- **A:** Strict automated tests + static checks + architecture boundaries enforced; zero known P0/P1 defects.
- **B:** Strong test coverage and clear boundaries, with minor known polish/tooling gaps tracked below.
- **C:** Functional but notable coverage, tooling, or drift gaps remain.

## Layer Grades (as of v1.31 on branch)

| Layer | Grade | Automated Checks | Known Gaps / Notes |
|---|---|---|---|
| `domain/` (Shared KMP) | **A** | JVM + JS/Node tests + `:domain:checkWebDomain` + generated doc tests (`SourcesDocTest`, `JointsDocTest`) (1.31: 1,071 JVM + 1,126 JS, all passed) | Pure Kotlin; deterministic offline rules (including the recovery code and when-to-upload rules in `cloud/`). |
| `app/` (Android) | **A** | Robolectric unit/UI/migration/contrast/screenshot tests (incl. full Settings & injury screens at 320 dp across 1×/1.3×/2×, and the cloud backup's crypto vectors, service, worker and screens) (1.31: 1,306 tests in 98 classes, 1,305 passed, 1 skipped) | No Kotlin linter (detekt/ktlint); real-device testing is manual (`README.md`). A cloud restore into the Android app is not checked on a phone; the shared test vectors stand in for it. |
| `web/` (PWA) | **A** | `npm run lint` (`web/scripts/lint.mjs`), strict `tsc` (`strict` + `noUncheckedIndexedAccess`), Vitest unit tests, Playwright iPhone + Android-UA + `@speed` timing suites (1.31: lint 0 issues; 1,864 unit tests; iPhone 558 passed / 12 skipped; Android-UA 286 passed / 12 skipped; `@speed` 6 of 6) | Browser tests run in Chromium only (WebKit pass is manual CI dispatch); real iOS Safari testing is manual (`README.md`). |
| `web/api/` (backup server) | **B** | Vitest with an in-memory Blob store (`npx vitest run api`); e2e routes `/api/backup/` to the same handler; a smoke test on the branch preview against the real private Blob store | No locking on the manifest and new-backup counter (rare lost update, accepted); the Hobby plan's Blob allowance is unconfirmed; the daily clean-up cron registers only on production and is checked after publish. |
| `docs/` & Harness | **A** | `AGENTS.md`, `CLAUDE.md`, `ARCHITECTURE.md`, `PLANS.md`, `QUALITY_SCORE.md`, `DESIGN.md`, `next-update.md` (older history archived), repo `verify`/`garden` skills | Keep `next-update.md` trimmed periodically via `/garden`. |
| CI & Cloud Setup | **A** | GitHub Actions (`tests.yml`) runs Kotlin + Web (incl. `npm run lint`) on every PR/push + manual WebKit dispatch; `.agents/environment.json` & `/home/antigravity/env-setup.sh` automate cloud setup | Timing checks (`@speed`) cannot run on shared CI runners (must run locally before release). |

## Scoped Exceptions & Accepted Trade-offs

- **Grey accent contrast against muted/secondary text:** Accepted by owner (documented in `DESIGN.md`); primary buttons still pass 6.67:1 (dark) / 7.91:1 (light).
- **Real Safari & real hardware:** Emulated in Chromium only; covered by the 10-step owner checklist in `README.md` after every release.
- **1 skipped Android test:** Pre-existing intentional skip; do not increase skipped count.
