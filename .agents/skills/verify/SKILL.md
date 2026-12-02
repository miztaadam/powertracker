---
name: verify
description: Shift-left verification loop tailored to Grit (powertracker). Runs web lint, typecheck, unit tests, build, Kotlin domain/app tests, checkWebDomain, and Playwright suites (iPhone, Android-UA, speed) with a 5-round fix cap and agent self-review.
---
# Grit Verify Loop

Run Grit's canonical checks from `AGENTS.md` and `CLAUDE.md` before finishing a task or asking the owner for `"publish"`.

## Guardrails

- Never run `playwright install` in cloud sessions (Chromium is pre-installed). Always pass `--trace off`.
- Never weaken lint rules, contrast checks, timing thresholds (`@speed`), or delete tests to get green.
- Never `git push`, merge to `main`, or run `rm -rf` without explicit owner approval.
- Run one Playwright command at a time (fixed ports 4173, 4174, 4175).

## Check Order (Fastest Feedback First)

1. **Web static & unit checks** (from `web/`):
   - `npm run lint`
   - `npm run typecheck`
   - `npm test`
   - `npm run build`
2. **Domain sync & Kotlin checks** (from repo root, two separate Gradle runs as CI does):
   - `./gradlew :domain:checkWebDomain` (if stale, run `./gradlew :domain:syncWebDomain`)
   - `./gradlew :domain:allTests`
   - `./gradlew :app:testDebugUnitTest`
3. **Browser checks** (from `web/`, sequentially — never concurrently):
   - `npx playwright test --trace off`
   - Android-phone UA pass (`E2E_UA=android npx playwright test --project e2e --trace off <specs from .github/workflows/tests.yml>`)
   - `npx playwright test --project=speed --no-deps --trace off` (alone, when nothing else competes for CPU)

## Fix Loop (Max 5 Rounds)

- If a check fails, read the failure log and follow any remediation instructions.
- Apply minimal root-cause fixes; never add retries or longer timeouts to timing-sensitive tests.
- Stop after round 5 if still red and report exact failing command, output, and what was tried.

## Self-Review Before Reporting

- Run `git status` and `git diff --stat` to confirm no machine-local files (`local.properties`, keys, `.env`) or unintended screenshot diffs are included.
- Report in plain English for the owner: what changed, what was checked, and what still needs a real phone.
