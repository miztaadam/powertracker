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
- **Packages:** `cloud/` (recovery code rules, when to upload), `coach/`, `e1rm/`, `guide/`, `history/`, `injury/`, `library/` (exercises, figures, focus cues, muscle areas), `model/`, `motion/`, `plan/`, `plates/`, `progress/`, `seed/`, `stack/`, `time/`, `unilateral/`, `validation/`.
- **Strict boundary:** Pure logic only. Zero Android, DOM, storage, or network dependencies.
- **Generated artifacts owned by `domain/`:**
  - `web/src/domain/generated/` (verified by `:domain:checkWebDomain`)
  - `docs/library/sources.md` and `docs/library/joints.md` (verified by domain tests)

### 2. `app/` — Android Application (Kotlin, Jetpack Compose, Room)
- **Data (`data/`, `data/db/`, `data/cloud/`):** Room database (exported schemas committed in `app/schemas/` for migration tests), DataStore preferences, JSON backup export/import (version 8). `data/cloud/` is the cloud backup: `CloudCrypto` (HKDF + AES-256-GCM), `CloudApi` (HTTPS to `https://grit-jet.vercel.app/api/backup/…` only), `CloudStore` (per-phone code and state, never in a backup file) and `CloudBackupService`.
- **Platform (`platform/`):** Foreground `RestTimerService`, haptic/sound alerts, `BiometricPrompt` app lock, and `CloudBackupWorker` (WorkManager: a run at launch once the lock is open, a forced run after a finished workout, and a daily run, all waiting for a network connection). Since 1.31 the app holds `INTERNET` for the cloud backup alone, plus WorkManager's `ACCESS_NETWORK_STATE` and `RECEIVE_BOOT_COMPLETED`; `network_security_config.xml` forbids plain-text (non-HTTPS) traffic; `allowBackup` stays `false`.
- **UI (`ui/`):**
  - `ui/theme/` & `ui/components/` — Grit design system (`DESIGN.md`).
  - Feature screens: `cloud/` (code screen, restore from cloud, Today cards), `today/`, `coach/`, `progress/`, `library/` (Exercises tab & picker), `plan/` (with `builder/` and `templates/`), `checkin/`, `guide/`, `lock/`, `motion/`.
- **Verification:** Robolectric unit, migration, layout-fit (320 dp at 1×/1.3×/2×), contrast (`TokenContrastTest`, `NoVoltTest`), and screenshot tests (`ScreenshotTest`, `LauncherIconTest`).

### 3. `web/` — iPhone-First Offline PWA (React 18, TypeScript 6, Vite 7)
- **Persistence (`src/db/`, `src/backup/`):** IndexedDB via Dexie (schema v8, matching Android JSON backup format) with older-copy safety guard (`AppOlderCopy`).
- **Cloud backup (`src/cloud/`):** Web Crypto HKDF + AES-256-GCM (`crypto.ts`), per-phone state (`state.ts`), uploads (`uploader.ts`: at launch, after Finish, when the page is hidden; at most once an hour unless forced) and restore (`restoreFromCloud.ts`). `api.ts` is the only web file allowed to call `fetch` for the network (enforced by `npm run lint`; the one other `fetch` loads the app's own sound files), and only same-origin `/api/backup/…`. The service worker never caches `/api/`.
- **Domain Bridge (`src/domain/`):** Thin TypeScript adapter over `src/domain/generated/`. Never edit `generated/` by hand.
- **Platform (`src/platform/`):** Service Worker update flow, Web Audio rest alert, Wake Lock / passkey app lock, strict CSP (`web/vercel.json`, `default-src 'self'`, `connect-src 'self'`; unchanged by the cloud backup).
- **Navigation & Back (`src/router.tsx`, `src/ui/components/historyCloses.ts`, `closeRequests.ts`):** Hash router. On iPhone/iPad, all `history` calls route through `historyCloses.ts` so Back/edge-swipe closes open sheets/dialogs/menus before navigating.
- **UI (`src/ui/`, `src/screens/`):** CSS custom properties (`tokens.css`) mirroring Android tokens 1:1, custom press physics (`press.css`, `pressHold.ts`), mode-switch motion (`ui/motion/`), dev showcase (`#/showcase`).
- **Verification:** Custom lint (`scripts/lint.mjs`), strict `tsc`, Vitest unit tests, Playwright browser tests (iPhone 13 emulation, Android Chrome UA pass, and isolated `@speed` timing suite).

### 4. `web/api/` — Backup Server (Vercel Functions, since 1.31)
- **Routes:** `api/backup/upload`, `list`, `download`, `takeover`, `delete` (thin wrappers over `api/_lib/backupServer.ts`) and the daily clean-up `api/backup-cleanup.ts`.
- **Storage:** the private Vercel Blob store `grit-backups` (`api/_lib/store.ts`), under the prefix `prod/` for production and `preview/` for branch previews. It holds only opaque encrypted bytes, a hash of each write key and a small manifest per backup id. The token (`BLOB_READ_WRITE_TOKEN`) lives in the Vercel project, never in the repository.
- **Rules:** the backup id and write key travel in headers, never in a URL; every request carries an API version (`X-Grit-Api`); uploads over 2 MB, more than 12 an hour per backup, or more than 50 new backups a day are refused; up to 10 copies are kept, one per day.
- **Clean-up:** a daily cron at 03:17 UTC (`web/vercel.json` `crons`), protected by `CRON_SECRET`, deletes backups with no upload for 2 years and day counters older than 2 days. Vercel registers crons for production deployments only.
- **Verification:** Vitest with an in-memory store (`api/_lib/memoryStore.ts`); the e2e tests route `/api/backup/` to the same handler.

## Cross-Cutting Invariants

1. **Cross-app backup parity:** Android and web share the same JSON backup schema (currently v8). Backup fixtures are tested in both directions.
2. **Version lockstep:** `app/build.gradle.kts` (`versionName` / `versionCode`) and `web/package.json` (`version`) are bumped together; `appVersion.test.ts` fails on mismatch.
3. **Only backups leave the phone:** Since 1.31 each app sends its log, encrypted on the phone with the lifter's recovery code, to `/api/backup/` on Grit's own Vercel project, and nothing else. The server cannot read it. Neither app contacts any other server; shared test vectors (`web/src/backup/__fixtures__/`) prove both apps make and read the same encrypted bytes.
4. **Fix forward:** Never roll web back below 1.17 due to IndexedDB schema compatibility.
