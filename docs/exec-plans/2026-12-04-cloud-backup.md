# Cloud Backup Implementation Plan

- **Status:** Complete (awaiting publish)
- **Branch:** `ccr-2f9842b5-owq43n`
- **Target version:** `1.31` (Android `versionCode` 51)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Every Grit install backs its log up automatically, encrypted with a recovery code, to a small server on Grit's own Vercel project, and any phone can restore it from that code.

**Architecture:** The shared `domain/` module gets the recovery-code rules and the when-to-upload policy, so both apps behave identically. Each app encrypts the existing backup JSON (version 8, unchanged) with AES-256-GCM using keys derived from the code by HKDF, and talks to five Vercel Functions under `web/api/backup/`. Those functions store opaque bytes in a private Vercel Blob store. A shared fixture of test vectors proves the two apps make and read the same bytes.

**Tech Stack:** Kotlin Multiplatform (domain), Kotlin/Compose/Room/DataStore/WorkManager (Android), React/Dexie/Web Crypto (web), Vercel Functions (Node 22, Web `Request`/`Response` handlers) with `@vercel/blob`.

**Spec:** `docs/superpowers/specs/2026-12-03-cloud-backup-design.md`. Read it first: it holds the owner's decisions and the screens.

## Global Constraints

- Release **1.31** on both apps (1.30 shipped from `main` on 2026-12-02 while this was planned): Android `versionName = "1.31"`, `versionCode = 51`; web `"version": "1.31.0"`. `BACKUP_VERSION` / `Backup.VERSION` stay **8**.
- `npm run lint` (`web/scripts/lint.mjs`) passes. Its `privacy/offline-only` rule gains exactly one exception: `cloud/api.ts`, the only web file allowed to call `fetch`. Change its message to say "only the cloud backup (`cloud/api.ts`) and local sound loading". Nothing else in the rule changes.
- The web CSP stays exactly as in `web/vercel.json` (`connect-src 'self'`). The web app only calls same-origin `/api/backup/…`. Android only calls `https://grit-jet.vercel.app/api/backup/…`.
- No secret goes in the repository. The Blob token and `CRON_SECRET` live in the Vercel project's environment.
- The backup id and write key never appear in a URL (path or query). They go in headers.
- Kept per phone and never in a backup file or export: the code, the device id, and every `cloud:*` value below. A file restore (`restoreBackup` / `BackupService.restore`) must leave them untouched.
- A cloud failure never opens a dialog and never interrupts logging. It shows only on the Settings line and on the 7-day card.
- Existing tests, e2e flows and committed screenshots must not change because of the code screen or the cards. The test seams below keep them off by default.
- The code alphabet is `0123456789ABCDEFGHJKMNPQRSTVWXYZ` (Crockford base32, no I L O U). The code is 25 characters, shown as `GRIT-XXXXX-XXXXX-XXXXX-XXXXX-XXXXX`.
- Key derivation: HKDF-SHA256 with IKM = UTF-8 of the normalized 25 characters, salt = UTF-8 `grit-cloud-backup-v1`, and three infos `id`, `write`, `encrypt`, 32 bytes each.
  - `backupId` = lowercase hex of the `id` bytes (64 characters).
  - `writeKey` = base64url without padding of the `write` bytes.
  - `encKey` = the `encrypt` bytes as an AES-256 key.
- Envelope: ASCII `GRT1` (4 bytes), then a 12-byte random nonce, then the AES-GCM ciphertext with its 16-byte tag. AAD = ASCII `GRT1`. The plaintext is the backup JSON as UTF-8, not compressed.
- API version 1, sent as the header `X-Grit-Api: 1` on every request.
- Server limits:
  - body at most **2 MB** (2,097,152 bytes);
  - at most **12 uploads per backup id per rolling hour**;
  - up to **10 copies per id, one per UTC day**, newest days kept;
  - ids with no upload for **730 days** deleted by the daily clean-up.
- Client timing: at most one non-forced upload attempt per **60 minutes**. The failing card shows after **7 days** of pending, unsaved changes.
- Exact copy, the same on both apps:

| Where | Text |
|---|---|
| Code screen title | `Your cloud backup is on` |
| Code screen body | `Grit backs up your log, locked with this code. You'll need it on a new phone.` |
| Code screen lead, after a takeover only | `Your backup code was used to restore another phone. This phone now backs up with a new code.` |
| Code screen buttons | `Save code…`, `I've saved it` |
| Code screen restore line | `Have a code from another phone?` with the button `Restore from it` |
| Share-sheet text for Save code | `My Grit backup code: GRIT-XXXXX-XXXXX-XXXXX-XXXXX-XXXXX` |
| Today card, code not saved | `Save your backup code. You'll need it on a new phone.` with the button `Show code` |
| Today card, failing | `Your log hasn't been backed up for 7 days.` with the buttons `Try now`, `Export a backup file` |
| Settings section header | `Cloud backup` |
| Settings status line | `Last saved today, 18:04` / `Last saved yesterday, 18:04` / `Last saved 9 days ago` / `Not saved yet` / `Update Grit to keep backing up` |
| Settings buttons | `Show recovery code`, `Restore from cloud backup` |
| Settings switch | `Back up automatically` |
| Switch-off dialog | title `Also delete your backups from the server?`, buttons `Keep them` / `Delete them` |
| Restore field label | `Recovery code`; button `Find backup` |
| Restore summary | `Backup from <medium date>, <short time> · <n> workouts` (`1 workout`); buttons `Restore`, `Choose an older copy` |
| Restore errors | `No backup found for this code. Check it and try again.` / `Couldn't reach the backup. Check your connection and try again.` / `Update Grit to restore this backup.` |
| File backup section | header `Backup file`; body `Save your log as a file, or restore one from a file.` (replaces `Your log lives only on this phone. Export a file now and then so you can restore it.`) |

## Per-phone state (both apps)

| Key (web `meta` / Android DataStore, outside `AppSettings`) | Type | Meaning |
|---|---|---|
| `cloud:code` | string | the normalized 25-character code |
| `cloud:device` | string | random UUID of this install |
| `cloud:on` | boolean, default true | the "Back up automatically" switch |
| `cloud:screenSeen` | boolean | the code screen was shown and closed by any means |
| `cloud:codeSaved` | boolean | `I've saved it` was tapped, or the code was typed to restore |
| `cloud:takenOver` | boolean | show the takeover lead on the next code screen |
| `cloud:takeoverPending` | boolean | this phone restored with a code and must claim it before uploading |
| `cloud:lastSuccessAt` | epoch ms or null | the last successful upload, or the restored copy's `savedAt` |
| `cloud:lastHash` | hex or null | SHA-256 of the last uploaded content, as hashed below |
| `cloud:pendingSince` | epoch ms or null | when an upload first became needed and had not yet succeeded |
| `cloud:lastAttemptAt` | epoch ms or null | the last upload attempt |
| `cloud:updateNeeded` | boolean | the server answered `UPDATE_GRIT` |

**Content hash:** SHA-256 hex of the backup JSON encoded with `exportedAt = 0`. The uploaded plaintext carries the real `exportedAt`.

**Empty log:** no sessions and no plan items on either side (`isNewUser` on both apps). An empty log is never uploaded.

## Server API (both apps depend on it exactly)

`POST /api/backup/<op>`, where `<op>` is one of `upload`, `list`, `download`, `takeover` or `delete`.

| Header | Required on | Value |
|---|---|---|
| `X-Grit-Api` | all | `1` |
| `X-Grit-Id` | all | `backupId` |
| `X-Grit-Key` | all | `writeKey` |
| `X-Grit-Device` | `upload`, `takeover`, `delete` | device id |
| `X-Grit-Copy` | `download`, optional | a copy's `day`; absent means the newest |

| Answer | Status and body |
|---|---|
| upload OK | `200 {"savedAt": <ms>}`; the body is the envelope as `application/octet-stream` |
| list OK | `200 {"copies":[{"day":"2026-12-01","savedAt":<ms>,"size":<bytes>}]}`, newest first |
| download OK | `200`, the envelope bytes |
| takeover OK | `200 {}`; makes the device header the current device |
| delete OK | `200 {}`; deletes the manifest and every copy. Only from the current device. |
| unknown id, or wrong key | `404 {"error":"NOT_FOUND"}` (the same answer for both). An upload to an unknown id creates it instead. |
| upload or delete from a device that is not current | `409 {"error":"TAKEN_OVER"}`; a delete then deletes nothing |
| `X-Grit-Api` missing or not `1` | `426 {"error":"UPDATE_GRIT"}` |
| body over 2 MB | `413 {"error":"TOO_LARGE"}` |
| over 12 uploads an hour for this id, or a new id past 50 new ids today | `429 {"error":"RATE_LIMITED"}` |
| malformed headers | `400 {"error":"BAD_REQUEST"}` |

- Storage paths, under the prefix `prod/` when `VERCEL_ENV === 'production'` and `preview/` otherwise:
  - `<prefix>b/<backupId>/manifest.json`, holding `{ v: 1, keyHash: <hex sha256 of writeKey>, device: string, copies: [{day, savedAt, size}], uploads: number[] }`. `uploads` lists the upload times in the last hour.
  - `<prefix>b/<backupId>/<day>.bin` for each copy.
- Key hashes are compared in constant time.
- Upload and takeover write the manifest only if it is still the version they read (Vercel Blob `head`'s etag, then a `put` with `ifMatch`). When it changed in between, the server reads it again and redoes the operation once, then answers `500 {"error":"SERVER_ERROR"}`. So a takeover is never undone by an upload that raced it. Not covered: the copy is written before the manifest, so an upload that loses that race may still have replaced that day's copy file.
- Responses carry `Cache-Control: no-store`.
- Nothing logs an id, a key or a body.

Client mapping of answers, both apps:

| Answer | Client result |
|---|---|
| 404 with the JSON body `{"error":"NOT_FOUND"}` | `NOT_FOUND` |
| 409 with the JSON body `{"error":"TAKEN_OVER"}` | `TAKEN_OVER` |
| 426 | `UPDATE_GRIT` |
| 413 | `TOO_LARGE` |
| 429 | `RATE_LIMITED` |
| network error, timeout, any other status (a 404 or 409 without that body included), or a body that isn't the expected JSON | `UNREACHABLE` |

The vite preview server answers unknown paths with `index.html` and status 200, so a 200 with an HTML body must come out as `UNREACHABLE`.

## Client upload order (both apps: web `maybeUpload`, Android `CloudBackupService.maybeUpload`)

Single-flight: a call made while one runs gets the running call's result. A forced call that arrives during a non-forced run waits for it, then runs once forced (forced callers meanwhile share that one run).

1. Return `disabled` if the test seam is set (web `cloudDisabled()`, Android `enabled == false`), and `off` if `on` is false.
2. If `takeoverPending`, claim first, before the hash check and the throttle: call `takeOver`.
   - On `NOT_FOUND` (the backup was deleted after the restore): clear `takeoverPending` and go on. The upload to the unknown id makes it again, with this device as the current one.
   - On any other failure: set `pendingSince ??= nowMs`, and return `updateNeeded` (setting `updateNeeded = true`) or `failed`. No upload is sent.
   - On success: clear `takeoverPending`.
3. Return `empty` if the log is empty, clearing `pendingSince`.
4. Export and hash. Return `unchanged` if the hash equals `lastHash`, clearing `pendingSince`, unless `CloudBackupPolicy.refreshDue(lastSuccessAt, nowMs)` (the last save more than 180 days ago): then go on and upload the same log, so the clean-up never deletes a backup in use.
5. Set `pendingSince ??= nowMs`.
6. Return `throttled` unless `CloudBackupPolicy.uploadNow(force, lastAttemptAt, nowMs)`.
7. Set `lastAttemptAt = nowMs`, then seal and upload.
8. Handle the answer:
   - OK: set `lastHash`, `lastSuccessAt = savedAt`, `pendingSince = null`, `updateNeeded = false`; return `uploaded`.
   - `TAKEN_OVER`: start a new code with `takenOver = true`; return `takenOver`.
   - `UPDATE_GRIT`: set `updateNeeded = true`; return `updateNeeded`.
   - anything else: return `failed`.

**After a cloud restore** (`adoptRestoredCode`, called only once the existing restore has resolved), set:
- the code;
- `takeoverPending = true`;
- `codeSaved = screenSeen = true`;
- `takenOver = false`;
- **`lastHash = null`**, so the restored log is uploaded once under this device;
- `lastSuccessAt = copy.savedAt`;
- `pendingSince = null`.

Then request a forced run without waiting for it.

## Client behaviour (both apps)

- **Launch order.** Lock first. Then the code screen, when the seam allows it and `on && !screenSeen` (after `ensureCode`). Then the guide gate's decision, which waits until the code dialog has closed or a cloud restore has run.
- **The upload triggers:** the app opening with the lock open (`force: false`), the app going to the background (`force: false`; web `visibilitychange` to hidden, Android the daily periodic work), a finished session (`force: true`), and `Try now` (`force: true`).
- **The switch.** Turning it off asks the switch-off dialog. `Delete them` calls `deleteAll` with this phone's device id; if that is `UNREACHABLE`, the switch stays on and the snackbar shows the "Couldn't reach the backup…" line. A phone with `takeoverPending` sends the takeover claim first, then deletes; a claim answering `NOT_FOUND` means there is nothing to delete (done, `takeoverPending` cleared). A delete answering `TAKEN_OVER` is done too: nothing of this phone's is on the server, so it takes the taken-over path (a new code, `takenOver`, shown at a later launch, no dialog in use), shows no line, and the switch stays off. Turning it on sets `on`, then `pendingSince ??= now`, then `maybeUpload({force: true})`.
- **The restore dialog** steps through:
  1. the `Recovery code` field and `Find backup`;
  2. the summary;
  3. `Choose an older copy`, which lists the copies by medium date and short time;
  4. `Restore`, which runs the existing file-restore confirm path (web `BackupCard`, Android `pendingRestore` in `SettingsScreen.kt`) (plans-lost warning, "Replace all data?" when there is a log, the safety copy);
  5. `adoptRestoredCode`, only after `restoreBackup` resolves.
- **Settings status line** comes from `CloudBackupPolicy.lastSavedLine` (`daysAgo` = calendar days between the device-local dates of `lastSuccessAt` and today; `time` = local `HH:mm`), or reads `Update Grit to keep backing up` when `updateNeeded`.


## Client test names (both apps)

The web uses these names. Android uses the same names in camelCase, in `CloudApiTest`, `CloudBackupServiceTest`, `CloudRestoreTest` and `CloudScreensTest`.

- **api** (web `api.test.ts`):
  - `api_sendsHeadersNotUrl`: the URL is exactly `/api/backup/upload` and every header is present;
  - `api_mapsStatuses`: each row of the client mapping table;
  - `api_htmlAnswer_isUnreachable`;
  - `api_fetchThrows_isUnreachable`.
- **uploader** (web `uploader.test.ts`):
  - `cloudUpload_emptyLog_uploadsNothing`;
  - `cloudUpload_unchanged_noRequest`;
  - `cloudUpload_throttledWithinTheHour_unlessForced`;
  - `cloudUpload_success_setsStateAndClearsPending`;
  - `cloudUpload_failure_keepsPendingSince`;
  - `cloudUpload_takenOver_startsNewCodeWithLead`;
  - `cloudUpload_updateGrit_setsFlag`;
  - `cloudTakeoverPending_claimsBeforeUpload`: takeover fails, so no upload request is made and `pendingSince` is set;
  - `cloudUpload_concurrentCalls_uploadOnce`;
  - `cloudUpload_disabledSeam_noRequest`;
  - `cloudUpload_off_noRequest`;
  - `cloudUpload_takeoverPending_claimsEvenWhenUnchangedOrThrottled`.
- **restore** (web `restoreFromCloud.test.ts`):
  - `findBackup_malformedCode_noRequest`, giving `NO_BACKUP`;
  - `findBackup_404_noBackup`;
  - `findBackup_newest_decryptsAndDecodes`;
  - `findBackup_olderDay`;
  - `findBackup_tooNew`, with a sealed version-9 file;
  - `findBackup_wrongKeyEnvelope_corrupt`;
  - `cloudRestore_refused_keepsState`: after `TOO_NEW`, `readCloudState` is unchanged and no takeover is sent;
  - `adoptRestoredCode_setsStateAndClaims`: with the server reachable, a takeover is sent, then exactly one upload under this device;
  - `adoptRestoredCode_offline_thenLaterClaimsBeforeUploading`.
- **screens** (web, Testing Library):
  - `codeDialog_saveCode_sharesText`;
  - `codeDialog_saved_hidesCard`;
  - `codeDialog_escape_marksSeenNotSaved`;
  - `codeDialog_takenOver_showsLead`;
  - `settingsCloud_lines`, covering each status line;
  - `settingsCloud_switchOff_keep`;
  - `settingsCloud_switchOff_delete_unreachable_staysOn`;
  - `todayCards_saveCode_and_failing`;
  - `backupReminder_onlyWhenCloudOff`;
  - `restoreDialog_wrongCode_message`;
  - `restoreDialog_restore_thenAdopts`.

## Review Focus

1. **Takeover with no signal.** A phone that restored from a code but couldn't reach the server must not upload under that code before its takeover succeeds. Otherwise the server answers `TAKEN_OVER` and the new phone wrongly drops the code it just restored. Covered by `cloudTakeoverPending_claimsBeforeUpload` (web Task 4, Android Task 7).
2. **The test server answers HTML with 200 for `/api/…`.** Every client call must treat a non-JSON or unexpected body as `UNREACHABLE`, quietly. Covered by `api_htmlAnswer_isUnreachable` (Task 4) and the e2e "no server" case (Task 5).
3. **Two triggers at once** (launch and page hidden, or finish and the worker). Uploads are single-flight on the web, and unique work (`KEEP`) on Android, so the manifest is never written twice at the same moment. Covered by `cloudUpload_concurrentCalls_uploadOnce` (Task 4).
4. **A typed code with look-alikes, spaces, lower case or the `GRIT-` prefix** finds the backup. A code containing `U` or the wrong length gives "No backup found" without any network call. Covered by the `RecoveryCode` tests (Task 1) and `findBackup_malformedCode_noRequest` (Task 4).
5. **A restore that is refused or cancelled** (too new, corrupt, Cancel on "Replace all data?") changes no `cloud:*` value and sends no takeover. Covered by `cloudRestore_refused_keepsState` (Task 4) and `CloudRestoreTest.refused_keepsState` (Task 7).

---

### Task 0: Hosting check and set-up (needs the owner's go-ahead before any change on Vercel)

**Files:**
- Modify: `docs/next-update.md` (a new "1.31 in progress" entry with the findings)

- [ ] **Step 1: Read the facts.** With the Vercel MCP tools (team `team_cOpku1ksrsr41LUydbrR2yBk`, project `prj_iU1KcVob2zqjZwnmYp3S6NvzSRbH`), or the dashboard through the owner, find:
  - the team's plan;
  - the project's root directory;
  - the Blob allowance (storage, simple and advanced operations each month) and what happens when it runs out;
  - whether Vercel Firewall rate-limit rules and daily cron jobs are available on that plan.

  Expected: root directory `web`. If it isn't `web`, every `web/api/` path in this plan moves to `<root>/api/`. Note that in the docs entry.
- [ ] **Step 1b: Reaching a preview from here.** Previews are behind Vercel login. Check whether the Vercel MCP `web_fetch_vercel_url` / `get_access_to_vercel_url` can send a `POST` with custom headers and a body. If not, and the `vercel` CLI isn't logged in here, ask the owner to approve a "Protection Bypass for Automation" secret. Keep it only in this session's environment, never in the repository. Record which route works; Task 3 Step 6 and Task 9 use it.
- [ ] **Step 2: Budget.** Assume 10 people × 30 uploads a month × 3 Blob writes, plus 30 clean-up lists a month. If that passes 50% of the advanced-operation allowance, raise the client gap from 60 minutes to 6 hours (Global Constraints) before Task 1, and note the change. If Blob isn't available at all, stop and report to the owner.
- [ ] **Step 3: Ask the owner** to approve, in plain words:
  - creating a private Blob store `grit-backups` connected to project `grit` for Production and Preview;
  - adding the `CRON_SECRET` environment variable (random, 32+ bytes, generated and entered without printing it);
  - and, if available, a Firewall rate-limit rule: `/api/backup/upload` at 30 requests a minute per IP.

  Make the changes only after a yes.
- [ ] **Step 4: Record** the plan, limits, root directory and what was set up in `docs/next-update.md`, then commit (`docs: 1.31 hosting check for cloud backup`).

### Task 1: Domain: recovery code and backup policy

**Files:**
- Create: `domain/src/commonMain/kotlin/com/powertracker/domain/cloud/RecoveryCode.kt`, `.../cloud/CloudBackupPolicy.kt`
- Create: `domain/src/commonTest/kotlin/com/powertracker/domain/cloud/RecoveryCodeTest.kt`, `.../CloudBackupPolicyTest.kt`
- Modify: `domain/src/jsMain/kotlin/com/powertracker/domain/web/GritDomain.kt` (exports), and its bridge test beside the others in `domain/src/jsTest/`
- Regenerate: `web/src/domain/generated/` (`./gradlew :domain:syncWebDomain`)

**Interfaces — Produces:**
- `object RecoveryCode`:
  - `ALPHABET: String`;
  - `LENGTH = 25`;
  - `fun fromRandom(bytes: ByteArray): String`, which needs exactly 25 bytes and maps character i to `ALPHABET[bytes[i] and 31]`;
  - `fun normalize(input: String): String?`;
  - `fun display(code: String): String`.
- `object CloudBackupPolicy`:
  - `MIN_GAP_MS = 3_600_000L` and `FAILING_AFTER_MS = 604_800_000L`;
  - `fun uploadNow(force: Boolean, lastAttemptAtMs: Long?, nowMs: Long): Boolean`;
  - `fun failingCardDue(on: Boolean, pendingSinceMs: Long?, nowMs: Long): Boolean`;
  - `fun saveCodeCardDue(on: Boolean, screenSeen: Boolean, codeSaved: Boolean): Boolean`;
  - `fun lastSavedLine(daysAgo: Int?, time: String): String`;
  - `fun workoutsText(n: Int): String`.
- JS, on `GritDomain`:
  - `recoveryCodeFromRandom(bytes: Int8Array): string`;
  - `recoveryCodeNormalize(input: string): string | null`;
  - `recoveryCodeDisplay(code: string): string`;
  - `cloudUploadNow(force: boolean, lastAttemptAtMs: number | null, nowMs: number): boolean`;
  - `cloudFailingCardDue(on: boolean, pendingSinceMs: number | null, nowMs: number): boolean`;
  - `cloudSaveCodeCardDue(on: boolean, screenSeen: boolean, codeSaved: boolean): boolean`;
  - `cloudLastSavedLine(daysAgo: number | null, time: string): string`;
  - `cloudWorkoutsText(n: number): string`.

  Milliseconds cross the bridge as `Double`.

- [ ] **Step 1: Write the failing tests.**

```kotlin
@Test fun normalize_acceptsFormsOfTheSameCode() {
    val c = "7KQ0M2XD9PA3HVEW8TN5RB61C"
    listOf(c, c.lowercase(), RecoveryCode.display(c), RecoveryCode.display(c).lowercase().replace('-', ' '),
        c.replace('0', 'O').replace('1', 'I'), c.replace('1', 'l')).forEach { assertEquals(c, RecoveryCode.normalize(it)) }
    assertEquals("01111", RecoveryCode.normalize("OIiLl" + "0".repeat(20))!!.take(5))
}
@Test fun normalize_rejects() {
    listOf("", "7KQ4M2XD9PA3HVEW8TN5RB6J", "7KQ4M2XD9PA3HVEW8TN5RB6JCX", "UKQ4M2XD9PA3HVEW8TN5RB6JC", "7KQ4M2XD9PA3HVEW8TN5RB6J!")
        .forEach { assertNull(RecoveryCode.normalize(it)) }
}
@Test fun display_groupsOfFive() = assertEquals("GRIT-7KQ4M-2XD9P-A3HVE-W8TN5-RB6JC", RecoveryCode.display("7KQ4M2XD9PA3HVEW8TN5RB6JC"))
@Test fun fromRandom_usesLowFiveBits() = assertEquals("0" + "Z" + "0".repeat(23), RecoveryCode.fromRandom(byteArrayOf(32, -1) + ByteArray(23)))
@Test fun uploadNow_gap() {
    assertTrue(CloudBackupPolicy.uploadNow(false, null, 0))
    assertFalse(CloudBackupPolicy.uploadNow(false, 1_000, 1_000 + 3_599_999))
    assertTrue(CloudBackupPolicy.uploadNow(false, 1_000, 1_000 + 3_600_000))
    assertTrue(CloudBackupPolicy.uploadNow(true, 1_000, 1_001))
}
@Test fun failingCard_after7Days_onlyWhenOn() {
    assertFalse(CloudBackupPolicy.failingCardDue(true, null, 10L * 86_400_000))
    assertFalse(CloudBackupPolicy.failingCardDue(true, 0, 604_799_999))
    assertTrue(CloudBackupPolicy.failingCardDue(true, 0, 604_800_000))
    assertFalse(CloudBackupPolicy.failingCardDue(false, 0, 604_800_000))
}
@Test fun saveCodeCard() {
    assertTrue(CloudBackupPolicy.saveCodeCardDue(true, true, false))
    assertFalse(CloudBackupPolicy.saveCodeCardDue(true, false, false)) // the screen itself is still to come
    assertFalse(CloudBackupPolicy.saveCodeCardDue(true, true, true))
    assertFalse(CloudBackupPolicy.saveCodeCardDue(false, true, false))
}
@Test fun lastSavedLine() {
    assertEquals("Not saved yet", CloudBackupPolicy.lastSavedLine(null, ""))
    assertEquals("Last saved today, 18:04", CloudBackupPolicy.lastSavedLine(0, "18:04"))
    assertEquals("Last saved yesterday, 18:04", CloudBackupPolicy.lastSavedLine(1, "18:04"))
    assertEquals("Last saved 9 days ago", CloudBackupPolicy.lastSavedLine(9, "18:04"))
}
@Test fun workouts() { assertEquals("1 workout", CloudBackupPolicy.workoutsText(1)); assertEquals("142 workouts", CloudBackupPolicy.workoutsText(142)) }
```

- [ ] **Step 2: Run** `./gradlew :domain:allTests --tests '*cloud*'`. Expected: FAIL (unresolved references).
- [ ] **Step 3: Implement both objects.** `normalize` does these in order:
  1. uppercase;
  2. drop spaces and `-`;
  3. if the result is 29 long and starts with `GRIT`, drop those 4;
  4. map `O`→`0`, `I`→`1`, `L`→`1`;
  5. require exactly 25 characters, all in `ALPHABET`.
- [ ] **Step 4: Add the JS exports and a bridge test** that `recoveryCodeNormalize(recoveryCodeDisplay(x)) === x`.
- [ ] **Step 5: Run** `./gradlew :domain:allTests`, then `./gradlew :domain:syncWebDomain`, then `./gradlew :domain:checkWebDomain`. Expected: PASS, and the generated files are updated.
- [ ] **Step 6: Commit** (`feat(domain): recovery code and cloud backup policy`), including `web/src/domain/generated/`.

### Task 2: Web crypto and the shared test vectors

**Files:**
- Create: `web/src/cloud/crypto.ts`, `web/src/cloud/crypto.test.ts`
- Create: `web/scripts/cloud-vectors.mjs` (one-off generator using `node:crypto` only, kept for the record)
- Create: `web/src/backup/__fixtures__/cloud-vectors.json`

**Interfaces — Produces:**
- `type CloudKeys = { backupId: string; writeKey: string; encKey: CryptoKey }`
- `deriveKeys(code: string): Promise<CloudKeys>`. `code` is already normalized.
- `seal(keys: CloudKeys, plaintext: string, nonce?: Uint8Array): Promise<Uint8Array>`. The nonce is random unless given, and only tests pass one.
- `open(keys: CloudKeys, envelope: Uint8Array): Promise<string>`. It throws `CloudDecryptError` on a wrong magic, a short envelope or a failed tag.
- `contentHash(text: string): Promise<string>`: lowercase hex SHA-256 of the UTF-8.
- `newCode(): string`: `grit.recoveryCodeFromRandom` over 25 bytes from `crypto.getRandomValues`.
- The fixture, read by Android in Task 6: `{ code, backupId, writeKey, encKeyHex, nonceHex, plaintext, envelopeBase64, contentHashHex }`. `plaintext` is the text of `web/src/backup/__fixtures__/web-v8.json`.

- [ ] **Step 1: Write `cloud-vectors.mjs`.** It implements the Global Constraints derivation and envelope with `node:crypto` (`hkdfSync`, `createCipheriv('aes-256-gcm')`), uses code `7KQ4M2XD9PA3HVEW8TN5RB6JC` and nonce `000102030405060708090a0b`, and writes the fixture. Run it with `node web/scripts/cloud-vectors.mjs` and commit its output.
- [ ] **Step 2: Write the failing tests:**
  - `deriveKeys_matchesVectors`: `backupId`, `writeKey` and the raw `encKey` (export it as `raw`) equal the fixture's values;
  - `seal_withFixedNonce_matchesVectors`: the base64 envelope equals `envelopeBase64`;
  - `open_vectorEnvelope_givesPlaintext`;
  - `open_tamperedByte_throws`, flipping the last byte;
  - `open_wrongMagic_throws`;
  - `seal_randomNonce_differsEachTime`;
  - `contentHash_matchesVectors`.
- [ ] **Step 3: Run** `cd web && npx vitest run src/cloud/crypto.test.ts`. Expected: FAIL, the module is missing.
- [ ] **Step 4: Implement `crypto.ts`** with `crypto.subtle`:
  - `importKey('raw', ikm, 'HKDF')`;
  - `deriveBits({name: 'HKDF', hash: 'SHA-256', salt, info}, …, 256)` three times;
  - `importKey` AES-GCM with `extractable: true`, so the test can compare it;
  - `encrypt({name: 'AES-GCM', iv, additionalData, tagLength: 128})`.
- [ ] **Step 5: Run** the same command. Expected: PASS.
- [ ] **Step 6: Commit** (`feat(web): cloud backup crypto and shared vectors`).

### Task 3: The server

**Files:**
- Create: `web/api/_lib/store.ts`, holding `type BlobStore` and `vercelBlobStore()`
- Create: `web/api/_lib/backupServer.ts`, holding `handleBackup`
- Create: `web/api/_lib/cleanup.ts`, holding `runCleanup`
- Create: `web/api/_lib/backupServer.test.ts`, `web/api/_lib/cleanup.test.ts`, and `web/api/_lib/memoryStore.ts` (a test fake)
- Create: `web/api/backup/upload.ts`, `list.ts`, `download.ts`, `takeover.ts` and `delete.ts`. Each is `export async function POST(request: Request): Promise<Response> { return handleBackup('<op>', request, vercelBlobStore(), Date.now(), prefix()) }`.
- Create: `web/api/backup-cleanup.ts`: `GET`, which checks `Authorization: Bearer ${process.env.CRON_SECRET}` (401 otherwise) and calls `runCleanup`.
- Modify: `web/vercel.json` to add `"crons": [{ "path": "/api/backup-cleanup", "schedule": "17 3 * * *" }]`. The headers stay byte-identical, and `src/csp.test.ts` must still pass.
- Modify: `web/package.json` to add the dependency `@vercel/blob` (latest stable at build time, pinned exactly). Run `npm install` to update the lock file.
- Modify: `web/vitest.config.ts` (`include` adds `api/**/*.test.ts`) and `web/tsconfig.json` (`include` adds `api`).
- Modify: `web/vite.config.ts`: `workbox.navigateFallbackDenylist: [/^\/api\//]`.
- **Imports in `web/api/`:** `web/package.json` is `"type": "module"` and Vercel runs these as Node ESM, so every relative import names the `.js` file (`import { handleBackup } from '../_lib/backupServer.js'`). TypeScript's `bundler` resolution and vitest map it to the `.ts` file, so the tests won't catch a missing extension; the preview smoke test in Step 6 will.
- **The new-id cap:** creating a new backup id also increments `<prefix>meta/new-ids-<UTC day>.json`. Past **50 new ids a day**, an upload to an unknown id answers `429 {"error":"RATE_LIMITED"}`. This holds whether or not the Firewall rule exists.

**Interfaces — Produces:**
- `type BlobStore`:
  - `getBytes(path: string): Promise<Uint8Array | null>`;
  - `putBytes(path: string, bytes: Uint8Array): Promise<void>`;
  - `delete(paths: string[]): Promise<void>`;
  - `list(prefix: string): Promise<string[]>`.

  `vercelBlobStore()` uses `@vercel/blob` `put` (with `access: 'private'`, `allowOverwrite: true`, `addRandomSuffix: false`), `get` (with `access: 'private'`, `useCache: false`), `del` and `list` with a cursor loop.
- `handleBackup(op: 'upload' | 'list' | 'download' | 'takeover' | 'delete', request: Request, store: BlobStore, nowMs: number, prefix: string): Promise<Response>`
- `runCleanup(store: BlobStore, nowMs: number, prefix: string): Promise<{ deletedIds: number }>`. It deletes every id whose newest copy's `savedAt` is more than 730 days old. It lists the `<prefix>b/` paths, reads only the manifests, and deletes in batches of 100.
- `prefix(): string` = `process.env.VERCEL_ENV === 'production' ? 'prod/' : 'preview/'`

- [ ] **Step 1: Write the failing tests** against `memoryStore()`, one per row of the Server API tables:
  - `upload_newId_creates_andListShowsIt`;
  - `upload_sameDay_replacesThatDaysCopy`;
  - `upload_11Days_keepsNewest10`;
  - `upload_wrongKey_404`;
  - `upload_otherDevice_409`;
  - `takeover_thenOldDeviceUpload_409_newDeviceUpload_200`;
  - `download_newestByDefault_andByDay`;
  - `download_unknownDay_404`;
  - `list_unknownId_404`;
  - `delete_removesEverything_thenList404`;
  - `apiVersionMissing_426`;
  - `body2MBPlusOne_413`;
  - `thirteenthUploadInAnHour_429_andAllowedAfterTheHour`;
  - `missingHeaders_400`;
  - `idInUrlIgnored` (a `?id=` query is never read);
  - `responses_noStore`;
  - `previewPrefix_separateFromProd`;
  - `newIds_51stInADay_429_existingIdsUnaffected`.

  For `runCleanup`: `cleanup_deletesOnlyIdsOlderThan730Days`.
- [ ] **Step 2: Run** `cd web && npx vitest run api`. Expected: FAIL.
- [ ] **Step 3: Implement.** Days are UTC `YYYY-MM-DD` from `nowMs`. `keyHash` is SHA-256 hex via `node:crypto`, compared with `timingSafeEqual`. An unknown id on `upload` creates a manifest with this key and device. `uploads` keeps only timestamps within the last hour.
- [ ] **Step 4: Run** `npx vitest run api && npm run typecheck && npm run lint && npm run build`. Expected: all pass. `dist/` holds no `api` code, because functions aren't bundled by Vite.
- [ ] **Step 5: Commit** (`feat(api): cloud backup functions and daily clean-up`).
- [ ] **Step 6: Smoke-test the real functions on the branch's preview deployment**, by the route Task 0 established. Push the branch, then wait for the preview to be `READY` (Vercel MCP `list_deployments`). Make a throwaway code with `node -e` and the Task 2 vectors script's derivation, then run upload, list, download, takeover, an upload from the old device (409), and delete. Expected: each answer as in the Server API table, and list answering 404 after delete. Then check the cron is registered for production in the project settings. Record the result in `docs/next-update.md` and commit. **Tasks 4 and 7 do not start until this passes.**

### Task 4: Web client logic

**Files:**
- Create: `web/src/cloud/api.ts`, `state.ts`, `uploader.ts`, `restoreFromCloud.ts`, with tests `api.test.ts`, `uploader.test.ts` and `restoreFromCloud.test.ts`
- Modify: `web/scripts/lint.mjs` (the one exception for `cloud/api.ts`, from Global Constraints).
- Modify: `web/src/backup/backup.test.ts`: add `restore_keepsCloudMeta`. `restoreBackup` must keep `cloud:*` rows; it does today, because only `aboutReplacedData` keys are deleted, so pin that.

**Interfaces:**
- Consumes: Task 1's `grit.*` cloud exports; Task 2's `deriveKeys`, `seal`, `open`, `contentHash` and `newCode`; `exportBackup`, `encodeBackup`, `decodeBackup` and `restoreBackup` from `src/backup/backup.ts`; `isNewUser` from `src/screens/guide/guideSeen.ts`.
- Produces, in `api.ts`:
  - `type CloudError = 'NOT_FOUND' | 'TAKEN_OVER' | 'UPDATE_GRIT' | 'TOO_LARGE' | 'RATE_LIMITED' | 'UNREACHABLE'`;
  - `type CloudResult<T> = { ok: true; value: T } | { ok: false; error: CloudError }`;
  - `type CopyInfo = { day: string; savedAt: number; size: number }`;
  - `uploadCopy(keys, deviceId, envelope): Promise<CloudResult<{ savedAt: number }>>`;
  - `listCopies(keys): Promise<CloudResult<CopyInfo[]>>`;
  - `downloadCopy(keys, day: string | null): Promise<CloudResult<Uint8Array>>`;
  - `takeOver(keys, deviceId): Promise<CloudResult<void>>`;
  - `deleteAll(keys): Promise<CloudResult<void>>`.

  Each request has a 20-second timeout.
- Produces, in `state.ts`:
  - `type CloudState`, with every key in the Per-phone state table as camelCase fields;
  - `readCloudState(db): Promise<CloudState>`;
  - `writeCloudState(db, patch: Partial<CloudState>): Promise<void>`;
  - `ensureCode(db): Promise<CloudState>`, which creates the code and device id once;
  - `startNewCode(db, nowMs, takenOver: boolean): Promise<void>`, which sets a new code and `screenSeen = codeSaved = false`, `takenOver`, `lastHash = null`, `lastSuccessAt = null`, `pendingSince = nowMs`, `takeoverPending = false`;
  - `cloudDisabled(): boolean`, true when `localStorage['grit:cloud'] === 'off'`, read like `guideGateOff`.
- Produces, in `uploader.ts`:
  - `type UploadOutcome = 'disabled' | 'off' | 'empty' | 'unchanged' | 'throttled' | 'uploaded' | 'failed' | 'takenOver' | 'updateNeeded'`;
  - `maybeUpload(db, opts: { force: boolean; nowMs: number }): Promise<UploadOutcome>`. It is single-flight: a call made while one runs returns the running promise.
- Produces, in `restoreFromCloud.ts`:
  - `type FoundBackup = { code: string; keys: CloudKeys; copies: CopyInfo[]; copy: CopyInfo; file: BackupFile; text: string }`;
  - `findBackup(input: string, day?: string): Promise<{ ok: true; found: FoundBackup } | { ok: false; error: 'NO_BACKUP' | 'UNREACHABLE' | 'UPDATE_GRIT' | 'TOO_NEW' | 'CORRUPT' }>`;
  - `adoptRestoredCode(db, found: FoundBackup, nowMs): Promise<void>`, as in "Client upload order": after a cloud restore.

- [ ] **Step 1: Write the failing tests** with a stubbed `fetch` and fake-indexeddb, as the existing db tests do, named as in "Client test names": the api, uploader and restore lists.
- [ ] **Step 2: Run** `cd web && npx vitest run src/cloud src/backup`. Expected: the new tests FAIL.
- [ ] **Step 3: Implement the four modules**, following "Client upload order".
- [ ] **Step 4: Run** the same command, then `npm run typecheck` and `npm run lint`. Expected: PASS.
- [ ] **Step 5: Commit** (`feat(web): cloud backup client`).

### Task 5: Web screens, cards, launch order and e2e

**Files:**
- Create: `web/src/screens/cloud/CodeDialog.tsx` (the code screen as a `Dialog`, so Back and Escape close it through the existing `closeRequests.ts` / `historyCloses.ts` paths)
- Create: `web/src/screens/cloud/RestoreFromCloudDialog.tsx`, `web/src/screens/cloud/CloudCards.tsx`, `web/src/screens/settings/CloudBackupCard.tsx`, `web/src/state/useCloudBackup.ts`, with tests beside each
- Modify: `web/src/App.tsx` (launch order and triggers), `web/src/screens/today/TodayScreen.tsx` (cards in `notice`), `web/src/screens/settings/SettingsScreen.tsx` (a `Cloud backup` section above `Backup`, renamed `Backup file`), `web/src/screens/settings/BackupCard.tsx` (new body text), `web/src/state/backupReminder.ts` (`useBackupReminder` due only when `cloud:on` is false), `web/src/state/useToday.ts` (after `finishSession` resolves: `maybeUpload(db, {force: true, nowMs: Date.now()})`, not awaited)
- Modify: `web/src/test/setup.ts`: in its `beforeEach`, also set `localStorage['grit:cloud'] = 'off'` (`CLOUD_KEY`, exported from `src/cloud/state.ts`) beside `GUIDE_KEY`, so `App.test.tsx`, the `useToday` finish tests and every other existing unit test never reach the code dialog or `fetch`. The cloud tests remove it.
- `useBackupReminder` treats the seam being set the same as `cloud:on` false, so the existing reminder tests keep passing unchanged.
- Modify: `web/e2e/storage.ts`: `CLOUD_OFF = { name: 'grit:cloud', value: 'off' }` goes in `SHARED_STATE`, `MOTION_ON` and `NEW_DEVICE`. Add `CLOUD_ON = withItems([MOTION_OFF, GUIDE_OFF])`, and extend the header comment.
- Create: `web/e2e/cloudBackup.spec.ts` (`test.use({ storageState: CLOUD_ON })`), with a fake server in `page.route('**/api/backup/*', …)` built on `handleBackup` and `memoryStore` from Task 3. Add it to the Android spec list in `.github/workflows/tests.yml`.
- Create: `web/e2e/cloudShots.spec.ts`, writing `docs/design/web/screens/cloud-code-{dark,light}.png` and `settings-cloud-{dark,light}.png` with `UPDATE_SCREENSHOTS=1`, following `screenshots.spec.ts`.

**Interfaces:**
- Consumes: Task 4, all of it.
- Produces: `useCloudBackup(db): { state: CloudState | null; saveCodeCardDue: boolean; failingCardDue: boolean; lastSavedLine: string; tryNow(): Promise<UploadOutcome>; markSaved(): Promise<void>; markScreenSeen(): Promise<void>; setOn(on: boolean, deleteFromServer: boolean): Promise<'ok' | 'unreachable'> }`.

- [ ] **Step 1: Write the failing unit tests** (Testing Library), named as in "Client test names": the screens list.
- [ ] **Step 2: Run** `cd web && npx vitest run src/screens src/state`. Expected: the new tests FAIL.
- [ ] **Step 3: Implement** the files above.
- [ ] **Step 4: Write `cloudBackup.spec.ts`** with these cases:
  - `firstLaunch_showsCode_thenGuideAfter`, using `NEW_DEVICE` with `grit:cloud` removed;
  - `backsUpAfterFinishingAWorkout`, where the fake server receives one upload;
  - `restoreFromCodeOnANewPage_takesOver_oldPageSeesNewCode`, with two browser contexts and one fake server;
  - `noServer_staysQuiet`, which drops the route so preview answers HTML: no dialog, and Settings shows `Not saved yet`;
  - `failingCardAfter7Days`, with a seeded `cloud:pendingSince`.

  Each case awaits `dialogListening` before sending Escape or Back.
- [ ] **Step 5: Run:**
  - `npm run lint`;
  - `npm run typecheck`;
  - `npm test`;
  - `npx playwright test --trace off`;
  - `E2E_UA=android npx playwright test --project e2e --trace off <the workflow's spec list>`.

  Expected: all pass, and `git status docs/design/screens` shows no changed existing shot.
- [ ] **Step 6: Shoot** the new shots: `UPDATE_SCREENSHOTS=1 npx playwright test --trace off e2e/cloudShots.spec.ts`. Run it twice to confirm they are byte-identical.
- [ ] **Step 7: Commit** (`feat(web): cloud backup screens, cards and launch order`).

### Task 6: Android crypto and the shared vectors

**Files:**
- Create: `app/src/main/kotlin/com/powertracker/data/cloud/CloudCrypto.kt`, `app/src/test/kotlin/com/powertracker/data/cloud/CloudCryptoTest.kt`

**Interfaces — Produces:**
- `class CloudKeys(val backupId: String, val writeKey: String, internal val encKey: ByteArray)`
- `object CloudCrypto`:
  - `fun deriveKeys(code: String): CloudKeys` (HKDF from `Mac("HmacSHA256")`, about 15 lines);
  - `fun seal(keys: CloudKeys, plaintext: String, nonce: ByteArray = random12()): ByteArray`;
  - `fun open(keys: CloudKeys, envelope: ByteArray): String`, which throws `CloudDecryptException`;
  - `fun contentHash(text: String): String`;
  - `fun newCode(): String` (`RecoveryCode.fromRandom` over 25 `SecureRandom` bytes).

- [ ] **Step 1: Write the failing tests.** Read `web/src/backup/__fixtures__/cloud-vectors.json` the way `BackupFixtureTest` reads the web fixtures, and write tests mirroring Task 2's seven, with the same names in camelCase.
- [ ] **Step 2: Run** `./gradlew :app:testDebugUnitTest --tests '*CloudCryptoTest*'`. Expected: FAIL.
- [ ] **Step 3: Implement** with `Cipher.getInstance("AES/GCM/NoPadding")`, `GCMParameterSpec(128, nonce)` and `updateAAD("GRT1".toByteArray())`.
- [ ] **Step 4: Run** the same command. Expected: PASS.
- [ ] **Step 5: Commit** (`feat(android): cloud backup crypto against the shared vectors`).

### Task 7: Android client logic, background work and network permission

**Files:**
- Create in `app/src/main/kotlin/com/powertracker/data/cloud/`: `CloudApi.kt`, `CloudStore.kt` and `CloudBackupService.kt`
- Create: `app/src/main/kotlin/com/powertracker/platform/CloudBackupWorker.kt`
- Create: `app/src/main/res/xml/network_security_config.xml` (`<base-config cleartextTrafficPermitted="false"/>`)
- Modify:
  - `AndroidManifest.xml`: remove the INTERNET `tools:node="remove"` line, add a normal INTERNET permission, and add `android:networkSecurityConfig`. `allowBackup` stays `false`.
  - `gradle/libs.versions.toml` and `app/build.gradle.kts`: add `androidx.work:work-runtime-ktx` and `androidx.work:work-testing` (test), latest stable, pinned.
  - `SettingsRepository.kt`: expose the DataStore as `internal val store` for `CloudStore`. One instance per file, as the comment in `GuideSeen.kt` explains.
  - `AppContainer.kt`: add `val cloud = CloudBackupService(...)`.
  - Add `fun interface CloudScheduler { fun request(force: Boolean) }` with `CloudScheduler.NONE` (does nothing), and `WorkManagerCloudScheduler(context)`, which enqueues the unique work.
  - `TodayViewModel` takes `cloudScheduler: CloudScheduler = CloudScheduler.NONE` and calls `request(true)` after a finish.
  - Only `MainActivity.onCreate` uses the WorkManager scheduler. It requests a launch run and schedules the daily periodic work. `PowertrackerApp` schedules nothing, because every Robolectric test runs it.
  - Any existing test that launches `MainActivity` initialises WorkManager with `WorkManagerTestInitHelper` (find them with `grep -rl MainActivity app/src/test`).
- Modify: `app/src/test/kotlin/com/powertracker/ManifestTest.kt`. `noInternetPermission` becomes `internetPermissionForCloudBackup_cleartextOff`: INTERNET is requested, `applicationInfo` has a network security config, and `NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted` is false. Change the class comment.
- Create tests: `CloudApiTest` (with a local `com.sun.net.httpserver.HttpServer` or a fake `HttpURLConnection` factory; the builder's choice), `CloudBackupServiceTest`, `CloudRestoreTest` and `CloudBackupWorkerTest`.

**Interfaces:**
- Consumes: Task 1 (`RecoveryCode`, `CloudBackupPolicy`), Task 6, `BackupService.export` / `restore`, `Backup.encode` / `decode`, `isNewUser`.
- Produces: the same shapes as the web's Task 4, in Kotlin:
  - `sealed interface CloudResult<out T>`;
  - `enum class CloudError`;
  - `data class CopyInfo(day: String, savedAt: Long, size: Long)`;
  - `class CloudApi(baseUrl: String = "https://grit-jet.vercel.app", open: (URL) -> HttpURLConnection = ...)`, with `upload`, `list`, `download`, `takeOver` and `deleteAll`. Timeouts are 20 s.
  - `class CloudStore(store: DataStore<Preferences>)`, with `state: Flow<CloudState>`, `update(patch)`, `ensureCode()` and `startNewCode(nowMs, takenOver)`;
  - `class CloudBackupService(backup: BackupService, store: CloudStore, api: CloudApi, isNewUser: suspend () -> Boolean)`, with `suspend fun maybeUpload(force: Boolean, nowMs: Long): UploadOutcome` (a `Mutex`, so single-flight), `suspend fun findBackup(input: String, day: String? = null): FindResult` and `suspend fun adoptRestoredCode(found: FoundBackup, nowMs: Long)`;
  - `CloudBackupWorker` (`CoroutineWorker`; `force` comes from input data). It is enqueued with `enqueueUniqueWork("cloud-backup", ExistingWorkPolicy.KEEP, …)` and `Constraints(NetworkType.CONNECTED)`, with exponential backoff, and returns `success` for every outcome except `failed`, which returns `retry`.
  - The periodic work is `"cloud-backup-daily"`, every 24 h.
  - The `"Disabled seam"`: `CloudBackupService` gets `enabled: Boolean`. `AppContainer` passes `true`; the existing tests build their own container or service with `false`.

- [ ] **Step 1: Write the failing tests** named as in "Client test names": the api, uploader and restore lists, in camelCase. Add `CloudBackupWorkerTest.failedOutcome_retries` and `successOutcome_succeeds` with `TestListenableWorkerBuilder`, and the manifest test.
- [ ] **Step 2: Run** `./gradlew :app:testDebugUnitTest --tests '*Cloud*' --tests '*ManifestTest*'`. Expected: FAIL.
- [ ] **Step 3: Implement**, following "Client upload order".
- [ ] **Step 4: Run** the same command. Expected: PASS.
- [ ] **Step 5: Commit** (`feat(android): cloud backup client, worker and network permission`).

### Task 8: Android screens, cards and launch order

**Files:**
- Create: `app/src/main/kotlin/com/powertracker/ui/cloud/CodeScreen.kt`, `RestoreFromCloud.kt` and `CloudCards.kt`, with tests `CloudScreensTest.kt` (Robolectric Compose, like `InjuryScreensTest`)
- Modify: `ui/AppShell.kt`. Add a parameter `cloudOnFirstLaunch: Boolean = false`, which `MainActivity` sets to `true`, as `guideOnFirstLaunch` is set. With it on and `!screenSeen`, the code screen shows after the lock and before the guide gate decides.
- Modify: `ui/plan/SettingsScreen.kt` (a `Cloud backup` section above the `Backup` card, which is renamed `Backup file` with the new body), `ui/today/TodayScreen.kt` (the two cards as `LazyColumn` items next to `welcome-back`) and `MainActivity.kt`.
- Modify: `app/src/test/kotlin/com/powertracker/ui/design/` screenshot tests. Add `cloud-code-{dark,light}` and `settings-cloud-{dark,light}` shots in `docs/design/screens/`.

**Interfaces:**
- Consumes: Task 7's `CloudBackupService`, `CloudStore` and `CloudState`.

Behaviour: as in "Client behaviour (both apps)", with these Android equivalents:
- `Save code…` uses `Intent.ACTION_SEND` with `text/plain` and the share text.
- System Back on the code screen counts as skipped.
- The restore flow reuses the existing `pendingRestore` confirm path in `SettingsScreen.kt`.

- [ ] **Step 1: Write the failing tests** named as in "Client test names": the screens list, in camelCase, plus `appShell_cloudGateOff_byDefault`.
- [ ] **Step 2: Run** `./gradlew :app:testDebugUnitTest --tests '*Cloud*'`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `./gradlew :app:testDebugUnitTest`. Expected: PASS, and no existing shot in `docs/design/screens/` changes apart from the Settings shots. Those change because of the new section; re-shoot them in Task 9.
- [ ] **Step 5: Shoot** the new shots with `-Pscreenshots.update=true`. Commit (`feat(android): cloud backup screens, cards and launch order`).

### Task 9: Release preparation (no publishing)

**Files:**
- Modify: `app/build.gradle.kts` (1.31 / 51), `web/package.json` and `web/package-lock.json` (1.31.0)
- Modify: `CLAUDE.md` (the "Nothing leaves the phone" bullet), `AGENTS.md` (Golden Principle 3, same meaning as the new `CLAUDE.md` bullet), `docs/ARCHITECTURE.md` ("Zero network egress" and the web section), `docs/QUALITY_SCORE.md` (new test counts), `docs/PLANS.md` (this plan to completed), `README.md` (line 5, the release's phone check as item 10), `web/README.md`, `docs/manual-checks.md` (the spec's phone checks: throwaway Safari tab and Chrome, never a restore into a real app), and `docs/next-update.md` (the 1.31 entry: the owner's decisions of 2026-12-03, what was checked, and the known limits from the spec)
- Re-shoot: the six Settings shots on each app (CLAUDE.md, "Versions"), committing only those that changed.

New wording for the `CLAUDE.md` bullet:

> **Only backups leave the phone.** Since 1.31 each app sends its log, encrypted on the phone with the lifter's recovery code, to `/api/backup/` on Grit's own Vercel project, and nothing else. The Android app has the internet permission for that alone; the web app's headers still allow connections to its own address only. Add no other network call.

- [ ] **Step 1: Bump the versions** and run `cd web && npx vitest run src/screens/settings/appVersion.test.ts`. Expected: PASS.
- [ ] **Step 2: Update the docs** listed above.
- [ ] **Step 3: Re-shoot** the Settings shots on both apps.
- [ ] **Step 4: Run every check** in `CLAUDE.md` "Checks before calling anything done", including the timing checks. Expected: all pass. Record the counts in the next-update entry.
- [ ] **Step 5: Push the branch, then re-run Task 3 Step 6's smoke test** on the final preview. Use a throwaway code from `newCode()`, and run upload, list, download, takeover, an upload from the old device answering 409, then delete. Expected: each answer as in the Server API table, and the list answering 404 after delete. Record the result.
- [ ] **Step 6: Commit** (`release: 1.31, cloud backup`), and tell the owner what changed, what was checked and what was not. Wait for "publish" (CLAUDE.md, "Releasing").
