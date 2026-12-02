# Grit Quality Score

Current quality assessment per layer. Updated via `/garden` or after major releases.

## Rubric

- **A:** Strict automated tests + static checks + architecture boundaries enforced; zero known P0/P1 defects.
- **B:** Strong test coverage and clear boundaries, with minor known polish/tooling gaps tracked below.
- **C:** Functional but notable coverage, tooling, or drift gaps remain.

## Layer Grades (as of v1.30 on branch)

| Layer | Grade | Automated Checks | Known Gaps / Notes |
|---|---|---|---|
| `domain/` (Shared KMP) | **A** | JVM + JS/Node tests + `:domain:checkWebDomain` + generated doc tests (`SourcesDocTest`, `JointsDocTest`) | Pure Kotlin; deterministic offline rules. |
| `app/` (Android) | **A** | Robolectric unit/UI/migration/contrast/screenshot tests (incl. full Settings & injury screens at 320 dp across 1×/1.3×/2×) | No Kotlin linter (detekt/ktlint); real-device testing is manual (`README.md`). |
| `web/` (PWA) | **A** | `npm run lint` (`web/scripts/lint.mjs`), strict `tsc` (`strict` + `noUncheckedIndexedAccess`), Vitest unit tests, Playwright iPhone + Android-UA + `@speed` timing suites | Browser tests run in Chromium only (WebKit pass is manual CI dispatch); real iOS Safari testing is manual (`README.md`). |
| `docs/` & Harness | **A** | `AGENTS.md`, `CLAUDE.md`, `ARCHITECTURE.md`, `PLANS.md`, `QUALITY_SCORE.md`, `DESIGN.md`, `next-update.md` (older history archived), repo `verify`/`garden` skills | Keep `next-update.md` trimmed periodically via `/garden`. |
| CI & Cloud Setup | **A** | GitHub Actions (`tests.yml`) runs Kotlin + Web (incl. `npm run lint`) on every PR/push + manual WebKit dispatch; `.agents/environment.json` & `/home/antigravity/env-setup.sh` automate cloud setup | Timing checks (`@speed`) cannot run on shared CI runners (must run locally before release). |

## Scoped Exceptions & Accepted Trade-offs

- **Grey accent contrast against muted/secondary text:** Accepted by owner (documented in `DESIGN.md`); primary buttons still pass 6.67:1 (dark) / 7.91:1 (light).
- **Real Safari & real hardware:** Emulated in Chromium only; covered by the 10-step owner checklist in `README.md` after every release.
- **1 skipped Android test:** Pre-existing intentional skip; do not increase skipped count.
