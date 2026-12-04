# Cloud backup with a recovery code: design

Owner request, 2026-12-03: "Could we add cloud backups in case a user completely destroys their phone?" Grit is
for the owner **and friends**. The owner would "rather not use accounts". Of three approaches (below) the owner
chose **B: Grit's own encrypted cloud backup, unlocked by a recovery code**, and chose that it **starts
automatically**. The rest of the behaviour below was proposed in the conversation and approved ("Looks good").
Items marked *(builder's call)* were not discussed.

## Why

Today a log survives a lost or smashed phone only if its owner remembered to export a file. Android's own backup
is off (`allowBackup="false"`), Android has no reminder, and on iPhone a web page cannot save a file by itself.
The owner wants friends who never open Settings to be covered too.

## Approaches considered

- **A. The phones' own backups.** Turn on Android Auto Backup (Google keeps the app's data; Grit stays offline)
  and make iPhone a one-tap export after each workout. Keeps "nothing leaves the phone", little work. Rejected:
  iPhone still needs a tap, and a sideloaded APK's restore on a new phone is uncertain.
- **B. Grit's own cloud backup with a recovery code (chosen).** Automatic on both apps, works between iPhone and
  Android, no accounts. Costs: Grit's "nothing leaves the phone" promise (data leaves encrypted), Android gets
  the internet permission back, a small server to keep, and a lost code means a lost backup.
- **C. A now, B later.** Not chosen.

## Goals

- Every Grit install backs itself up, encrypted, without the lifter doing anything.
- On a new phone (either kind), typing the recovery code brings the log back.
- No accounts, no email, no passwords. The server operator (the owner) cannot read anyone's log.
- Up to 10 copies are kept, **one per day** (a later upload the same day replaces that day's copy), so the
  copies span 10 different days and a bad copy cannot quickly push out the good ones *(refined while writing up;
  the conversation said "the last 10 backups")*.

## Non-goals

- Sync. Two phones never share one log; each phone has its own code. (The owner's iPhone and Android phone keep
  their own logs, as today.)
- Recovering a lost code. There is nothing to recover it from, by design.
- Changing the backup file format. The cloud copy is the same JSON the **Export backup** button writes (backup
  version 8 today), encrypted. **Export backup** and **Restore backup** stay as they are.

## Anti-goals (a failure even if it works)

- The server, its logs or Vercel can read a lifter's data, or tell whose backup is whose.
- A stranger can read, overwrite or delete someone's backups without their code.
- Two phones keep overwriting each other's backups under one code.
- A backup failure interrupts a workout or shows an error dialog. Failures are quiet until the 7-day card.
- Any network call other than to Grit's own backup address. The web app's Content-Security-Policy stays
  `connect-src 'self'`.
- Rolling the web app back below 1.17 (still applies: fix forward).

## What the lifter sees

### First launch after the update (and on a fresh install)

```
  Your cloud backup is on
  Grit backs up your log, locked with this code.
  You'll need it on a new phone.

      GRIT-7KQ4-M2XD-9PLA-3HVE-W8TN

  [ Save code… ]        [ I've saved it ]

  Have a code from another phone?  Restore from it
```

- **Save code…** opens the share sheet with the code as text (password manager, Notes, Messages to self). A
  screenshot also works; the screen says nothing against it.
- **I've saved it** closes the screen and records that the code was saved.
- Closing the screen any other way (Back, Escape) counts as skipped: backups still run, and a small card on Today
  ("Save your backup code. You'll need it on a new phone." with **Show code**) shows until **I've saved it** is
  tapped.
- **Restore from it** is the same flow as Settings → Restore from cloud backup (below). It is offered on this
  screen whether or not the phone has a log; with a log, the usual "Replace all data?" confirm applies.
- A phone with an empty log uploads nothing until it has something to back up.

- **Where it sits among what already opens at launch** *(my call)*: after App lock is unlocked, and never on top of
  another dialog. On a phone with no log it comes **before** the new-user guide (so someone restoring isn't walked
  through the guide first); the guide follows only if they didn't restore. The install card is unaffected.

### Settings: a "Cloud backup" section

```
  CLOUD BACKUP
  Last saved today, 18:04                (or: "Not saved yet" / "Last saved 9 days ago")
  [ Show recovery code ]
  [ Restore from cloud backup ]
  Back up automatically            [on]
```

- **Show recovery code** shows the first-launch screen's code part with **Save code…** and **I've saved it**.
- **Back up automatically** off: no more uploads. Turning it off asks "Also delete your backups from the server?"
  with **Keep them** / **Delete them** *(my call, not discussed)*. Turning it back on resumes under the same code.
- The existing **Export backup** / **Restore backup** buttons stay, below, as "Backup file".

### Restoring on a new phone

1. **Restore from cloud backup** → a field for the code. Typing ignores case, spaces and dashes, and accepts the
   look-alikes O/0 and I/L/1 *(builder's call on the exact alphabet)*.
2. Grit fetches the newest backup and shows "Backup from Tue 1 Dec 2026, 18:04 · 142 workouts" with **Restore**
   and **Choose an older copy** (the up to 10 kept copies by date).
3. **Restore** runs the existing restore: the same "too new" refusal, the same "This backup has no … plan"
   warning, the same "Replace all data?" when the phone has a log.
4. Only once the restore has fully succeeded does this phone **take over the code** and keep backing up under it.
   A refused restore ("too new"), a Cancel, or a failure takes nothing over, so the old phone is not disturbed.
5. The restoring phone's own previous code is dropped. Any copies it already uploaded stay on the server until the
   2-year clean-up *(my call)*.
6. A wrong code: "No backup found for this code. Check it and try again." Nothing changes.
7. No signal: "Couldn't reach the backup. Check your connection and try again."

### The old phone, if it still works

On its next upload the server answers that another phone took over. The old phone stops using that code, makes a
new one, and shows: "Your backup code was used to restore another phone. This phone now backs up with a new
code." followed by the first-launch code screen. Its own log is untouched.

### When backups keep failing

If no upload has succeeded for 7 days while there was something to upload (no signal, server down), a card on
Today: "Your log hasn't been backed up for 7 days." with **Try now** and **Export a backup file**. On the web this
replaces the current 14-day "export a backup" reminder, which then only appears when cloud backup is turned off.
Android gains the same card (it has no reminder today).

## When it backs up

- After a workout is finished, and after other changes to the log, at most once an hour *(builder's call on the
  exact throttle; keep within the storage allowance below)*.
- Only when the log changed since the last successful upload.
- **Android:** in the background with WorkManager (needs a network connection; retries with backoff). Android
  loses nothing if the app is closed.
- **Web:** while Grit is open (iPhone has no background sync for web pages): on launch if a change is pending,
  after finishing a workout, and when the page is hidden if a change is pending. Pending changes survive a closed
  tab and go up on the next launch. The service worker must never cache `/api/` requests.

## How it works

### The code and what is derived from it

- The code is 25 random characters from a 32-letter alphabet (125 bits), shown as `GRIT-` and five groups of 5.
  Generated on the phone with a secure random source. *(Builder may add a check character to catch typos.)*
- From the code, on the phone, HKDF-SHA256 derives three separate values: **backup id** (sent to the server; names
  the storage), **write key** (proves to the server the request comes from someone with the code) and
  **encryption key** (AES-256-GCM; never leaves the phone).
- The server stores only the id, a hash of the write key, and encrypted bytes. It can't link an id to a person.
- Encryption: AES-256-GCM, a fresh random 12-byte nonce per upload, the backup JSON as plaintext (optionally
  compressed first: *builder's call*), a short version header so the format can change later.
- **Both apps must produce and read the same bytes.** Shared test vectors (a fixed code → the three derived
  values, and a fixed plaintext + nonce → ciphertext) live with the existing cross-app fixtures in
  `web/src/backup/__fixtures__/`, and both test suites check them. An Android-made cloud backup must restore on
  the web and the other way round.
- Kept on the phone, never in a backup file or export: the code, a random **device id**, whether the code was
  saved, the last successful upload time, the last uploaded content's hash, and the auto-backup switch. A manual
  **Restore backup** from a file keeps the phone's own code.

### The server

- **The backup id and write key never appear in a URL** (path or query): they go in headers or the body, so request
  logs cannot tie an id to an address.
- **Every request carries an API version.** Android cannot update itself, so 1.31 phones will call this API for a
  long time. The server can answer "update Grit", which the apps show as "Update Grit to keep backing up" (quietly,
  on the Settings line and the 7-day card), never as a dialog.

- Vercel Functions under `web/api/` in the existing Vercel project `grit` (it serves https://grit-jet.vercel.app),
  so the web app's calls stay same-origin. The Android app calls `https://grit-jet.vercel.app/api/…`.
- Storage: a **private** Vercel Blob store connected to the project. Per backup id: a small manifest (hash of the
  write key, current device id, list of kept copies with dates, last write time) and up to 10 copies, one per day.
- Operations (the exact routes and shapes are the builder's call):
  - **Upload** (id, write key, device id, encrypted bytes). First upload for an id creates it. Later uploads must
    present the matching write key, and the current device id, or get a distinct "taken over" answer. Keeps the
    copies of the 10 most recent days that had an upload, one per day (a later upload the same day replaces that day's copy).
  - **List copies** and **download a copy** (id, write key).
  - **Take over** (id, write key, new device id): makes the new phone the current one. Used by restore.
  - **Delete all** (id, write key, device id): used by "Delete them". Only the current device may delete; from any
    other the answer is "taken over" and nothing is deleted, so a phone whose code was taken over cannot wipe the live
    phone's backup. A restored phone that has not yet claimed the code claims it first, then deletes.
- Limits: refuse uploads over 2 MB *(builder may tune; today's sample backup is ~23 KB)*; limit uploads per id
  (for example 12 an hour) and new ids per caller (for example 5 a day), with the Vercel Firewall's rate limiting
  or in the function. Answers never reveal whether an id exists to a caller without its write key beyond what
  restore needs ("no backup found").
- Clean-up: a daily scheduled job (Vercel cron; not Blob's own expiry, which charges an extra operation per 60 days
  on every upload) deletes every backup id with no upload for 2 years.
- Preview deployments (branch builds) must not touch real backups: a separate store or prefix for previews.
  Previews are behind Vercel's login today (SSO protection on all but the custom domains), so testing the API on a
  preview needs the protection bypass.
- Cost: this must fit in the free allowance of the owner's Vercel plan. **Not yet confirmed:** the plan the `AFen`
  team is on, its Blob allowance and what happens when it is used up, whether Firewall rate limiting and a daily
  cron are available on it, and whether the project's root directory is `web/` (so `web/api/` deploys as
  functions). The documentation search and the project details available here did not show these. Budget the Blob operations: around 10
  people × about 30 uploads a month, each upload a few operations. *The builder confirms the plan's actual Blob
  and function limits in the Vercel dashboard before building, and reports them.*
- No secrets in the repository. The Blob token comes from the project's environment on Vercel.

### Android changes

- Re-allow the internet permission (`AndroidManifest.xml` removes it today) and allow HTTPS only, to that one
  host if practical. `allowBackup` stays `false`.
- WorkManager added for background uploads.
- First-launch screen, Settings section, restore flow, Today cards, the takeover message: as above.

### Tests and screenshots

- The test servers have no `/api/`. "Backup server unreachable" is the quiet, normal path there: no dialogs, no
  cards until 7 days have passed.
- Existing e2e flows and the committed Today and Settings screenshots must not change because of the new screen or
  cards: tests seed the "code saved" and "first-launch screen seen" state, and only the new tests and new shots
  show them.
- The server functions get their own unit tests with the Blob store faked.

### Web changes

- No CSP change. Cloud calls go to `/api/` on the same origin.
- The same screens and cards. The backup reminder changes as described in "When backups keep failing".

## Release and documentation

- One release of both apps, **1.31** (1.30 shipped from `main` meanwhile), with the usual version bump, Settings re-shots and screenshots of the new
  screens on both apps. The backup file version does not change.
- The owner decision that ends "nothing leaves the phone" is recorded in `docs/next-update.md`, and the wording
  is updated in `CLAUDE.md` ("Nothing leaves the phone"), `README.md` (line 5), and anywhere the apps or docs say
  so.
- Phone checks: **the owner has no spare phone (owner, 2026-12-03), and the checks must never replace a real log.**
  They use throwaway copies: Grit in a Safari tab on the iPhone (its storage is separate from the home-screen app)
  and Grit in Chrome on the Android phone. Log a test set in the Safari tab, restore its code in Chrome, and see the
  set; back in the Safari tab, see the takeover message and a new code. On the real apps, only non-destructive
  checks: the code screen appears once, Settings shows "Last saved", turning the switch off stops uploads, and a
  workout finished with no signal goes up later. Restoring into the Android app itself is not checked on a phone;
  the shared test vectors are what show the two apps read each other's cloud backups. Say so in the release notes.
- Setting up the Blob store and its connection on Vercel is a change to the live hosting: it is done with the
  owner's go-ahead, and the store is created before the release is published.

## Known limits (to tell the owner and friends)

- Automatic backup only helps someone who has kept their code. On iPhone, clearing Safari's website data (or
  Safari removing it) deletes the code together with the log, so the code must be saved somewhere else.
- A lost code cannot be recovered.

## Left to the builder

The code alphabet and check character, compression, exact throttle and limits within the budget, the API routes
and payload shapes, how rate limiting is done, the Android HTTP client, and where the crypto lives (each app, or
the shared `domain/` module if practical), provided the shared test vectors pass on both.
