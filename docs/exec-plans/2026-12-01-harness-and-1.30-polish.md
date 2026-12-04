# Harness, Docs Gardening & v1.30 UI/UX Polish

- **Status:** Published (`main` `583ca61`, 2026-12-02)
- **Branch:** `release-1.30-polish-and-harness` (merged `--no-ff` into `main`)
- **Target version:** `1.30` (Android `versionCode` 50)

## Goal
1. Make cloud Antigravity sessions start ready for Grit (Android SDK 37, web deps, and safe GEMSKILLS UI/UX skills).
2. Establish a structured repo harness (`AGENTS.md`, `docs/ARCHITECTURE.md`, `docs/PLANS.md`, `docs/QUALITY_SCORE.md`, repo `verify`/`garden` skills, shift-left `web/scripts/lint.mjs`) and garden stale docs (`web/README.md`, `docs/next-update.md` archive).
3. Ship **Grit 1.30** across Android and web:
   - Fix narrow-phone (320 dp) Android weekday chips at 1×, 1.3×, and 2× text size (Settings, Plan Builder, Templates).
   - Add mobile-native drag-to-dismiss on web bottom sheets (`Dialog` `variant="sheet"`) with 1:1 tracking, velocity threshold, and zero impact on Back/Escape/reduced motion.
   - Add interactive touch/pointer point inspection (scrubbing) on Progress `LineChart` (both Android and web).
   - Resolve verified high-value findings from `docs/polish-audit-2026-11-24.md`:
     - Mobile-native CSS/press polish (`html` `overscroll-behavior: none`, button `touch-action`/`user-select` defaults, `.settings-link`/`.tpl-row`/`.bb-row` press & `:active` parity, `TodayScreen.tsx` & Android reduced-motion scroll gating, `ModeSwitchOverlay.css` light-scheme colors, dead `eslint-disable` removal).
     - Android `SegmentedChoice` 48 dp touch target and overflow wrap at 2× text, `SettingsScreen` guide row `pressClickable` & error-caught updates & wrapping backup buttons, `SectionHeader` redundant `statusBarsPadding`, Plan `Known bests` first-frame flash, Plan edit archived exercise name, Exercises header first-frame flash, Bodyweight dialog validation message parity, Plan Builder saving disabled state on web, Plan Add form error retention on web, web Today in-memory state reset after backup restore, singularization (`1 set`), and curly apostrophe fix.

## Verification Plan
- Web: `npm run lint`, `npm run typecheck`, `npm test`, `npm run build`, Playwright iPhone suite, Android-UA suite, isolated `@speed` suite.
- Kotlin / Android: `./gradlew :domain:checkWebDomain`, `./gradlew :domain:allTests`, `./gradlew :app:testDebugUnitTest`.
- Re-shoot changed Settings screenshots (for version 1.30) on both apps; verify zero unintended visual regressions.
- Update `docs/next-update.md`, `README.md` item 10, `docs/manual-checks.md`, and `docs/QUALITY_SCORE.md`.
- Stop on branch and wait for owner `"publish"` before merging or pushing `main`.
