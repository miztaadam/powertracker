# Grit Architecture

Grit is an offline-first lifting logbook and rules-based coach built as two native-feeling clients (`app/` for Android, `web/` for iPhone/mobile web) over a single shared Kotlin Multiplatform core (`domain/`).

## System Layers

```
┌──────────────────────────┐        ┌──────────────────────────────┐
│     Android (`app/`)     │        │        Web (`web/`)          │
│ Kotlin · Compose · Room  │        │ React · Vite · Dexie · PWA   │
│ DataStore · Biometric    │        │ WebAuthn/Passkey · SW        │
└────────────┬─────────────┘        └──────────────┬───────────────┘
             │ direct project dep                  │ compiled JS
             │ (`implementation(project(":domain"))`)│ (`web/src/domain/generated/`)
             ▼                                     ▼
┌──────────────────────────────────────────────────────────────────┐
│                  Shared Core (`domain/`)                         │
│  Kotlin Multiplatform (JVM + JS) — pure, deterministic, offline  │
│  Coach rules · e1RM · Plates · Library · Injuries · Plan Builder │
└──────────────────────────────────────────────────────────────────┘
```

## Module Ownership & Boundaries

### 1. `domain/` — Shared Rules & Maths (Kotlin Multiplatform)
- **Targets:** JVM (consumed directly by Android) and JS (compiled into `web/src/domain/generated/` via `./gradlew :domain:syncWebDomain`).
- **Packages:** `coach/`, `e1rm/`, `guide/`, `history/`, `injury/`, `library/` (exercises, figures, focus cues, muscle areas), `model/`, `motion/`, `plan/`, `plates/`, `progress/`, `seed/`, `stack/`, `time/`, `unilateral/`, `validation/`.
- **Strict boundary:** Pure logic only. Zero Android, DOM, storage, or network dependencies.
- **Generated artifacts owned by `domain/`:**
  - `web/src/domain/generated/` (verified by `:domain:checkWebDomain`)
  - `docs/library/sources.md` and `docs/library/joints.md` (verified by domain tests)

### 2. `app/` — Android Application (Kotlin, Jetpack Compose, Room)
- **Data (`data/`, `data/db/`):** Room database (exported schemas committed in `app/schemas/` for migration tests), DataStore preferences, JSON backup export/import (version 8).
- **Platform (`platform/`):** Foreground `RestTimerService`, haptic/sound alerts, `BiometricPrompt` app lock. No `INTERNET` permission.
- **UI (`ui/`):**
  - `ui/theme/` & `ui/components/` — Grit design system (`DESIGN.md`).
  - Feature screens: `today/`, `coach/`, `progress/`, `library/` (Exercises tab & picker), `plan/` (with `builder/` and `templates/`), `checkin/`, `guide/`, `lock/`, `motion/`.
- **Verification:** Robolectric unit, migration, layout-fit (320 dp at 1×/1.3×/2×), contrast (`TokenContrastTest`, `NoVoltTest`), and screenshot tests (`ScreenshotTest`, `LauncherIconTest`).

### 3. `web/` — iPhone-First Offline PWA (React 18, TypeScript 6, Vite 7)
- **Persistence (`src/db/`, `src/backup/`):** IndexedDB via Dexie (schema v8, matching Android JSON backup format) with older-copy safety guard (`AppOlderCopy`).
- **Domain Bridge (`src/domain/`):** Thin TypeScript adapter over `src/domain/generated/`. Never edit `generated/` by hand.
- **Platform (`src/platform/`):** Service Worker update flow, Web Audio rest alert, Wake Lock / passkey app lock, strict CSP (`web/vercel.json`, `default-src 'self'`).
- **Navigation & Back (`src/router.tsx`, `src/ui/components/historyCloses.ts`, `closeRequests.ts`):** Hash router. On iPhone/iPad, all `history` calls route through `historyCloses.ts` so Back/edge-swipe closes open sheets/dialogs/menus before navigating.
- **UI (`src/ui/`, `src/screens/`):** CSS custom properties (`tokens.css`) mirroring Android tokens 1:1, custom press physics (`press.css`, `pressHold.ts`), mode-switch motion (`ui/motion/`), dev showcase (`#/showcase`).
- **Verification:** Custom lint (`scripts/lint.mjs`), strict `tsc`, Vitest unit tests, Playwright browser tests (iPhone 13 emulation, Android Chrome UA pass, and isolated `@speed` timing suite).

## Cross-Cutting Invariants

1. **Cross-app backup parity:** Android and web share the same JSON backup schema (currently v8). Backup fixtures are tested in both directions.
2. **Version lockstep:** `app/build.gradle.kts` (`versionName` / `versionCode`) and `web/package.json` (`version`) are bumped together; `appVersion.test.ts` fails on mismatch.
3. **Zero network egress:** Neither app contacts external servers.
4. **Fix forward:** Never roll web back below 1.17 due to IndexedDB schema compatibility.
