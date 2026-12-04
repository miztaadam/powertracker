# Grit web

The iPhone-first, offline PWA version of Grit. It shares its coach and maths with the Android app
through the Kotlin domain in `../domain`, compiled to JavaScript and committed in `src/domain/generated/`.

## Develop

```sh
npm ci
npm run dev          # dev server, with the design-system showcase at `#/showcase`
npm test             # unit tests (Vitest)
npm run typecheck
npm run build        # production build in dist/
npm run e2e -- --trace off
```

The picker's timing checks ("picker speed") are their own Playwright project, `speed`, which runs after
everything else so nothing competes with them. To run them alone: `npm run e2e -- --trace off --project=speed --no-deps`.

After changing `../domain`, regenerate the committed JavaScript and check it is current:

```sh
./gradlew :domain:syncWebDomain
./gradlew :domain:checkWebDomain
```

## Cloud backup server (`api/`)

Since 1.31 the app backs each phone's log up, encrypted on the phone with its recovery code, to Vercel Functions
in this folder's `api/`, deployed with the site (so the calls stay same-origin and the CSP keeps `connect-src 'self'`):

- `api/backup/` — `upload`, `list`, `download`, `takeover` and `delete`, thin wrappers over `api/_lib/backupServer.ts`.
- `api/backup-cleanup.ts` — the daily clean-up (Vercel cron at 03:17 UTC in `vercel.json`, protected by `CRON_SECRET`).
- `api/_lib/store.ts` — the private Blob store `grit-backups`, under `prod/` in production and `preview/` on branch
  previews; `api/_lib/memoryStore.ts` is the in-memory store the tests use.

`src/cloud/api.ts` is the only file in the app allowed to call `fetch` for the network (`npm run lint` fails on any
other; the one other `fetch`, in `src/ui/motion/modeSwitchFeedback.ts`, loads the app's own sound files). The
service worker never serves `/api/`. The server's tests (and `src/cloud/api.test.ts`, which the same filter picks up):

```sh
npx vitest run api
```

The Blob token (`BLOB_READ_WRITE_TOKEN`) and `CRON_SECRET` live in the Vercel project's environment, never here.
The browser tests have no server: they route `/api/backup/` to the same handler on an in-memory store
(`e2e/cloudBackup.spec.ts`), and an unreachable server is the quiet, normal path elsewhere.

## End-to-end tests

They run in Chromium with iPhone 13 emulation against `vite preview` (there is no WebKit in the
container). Real Safari checks are the manual list in the top-level `README.md`.
`vite preview` sends the Content-Security-Policy from `vercel.json`, so the tests run under the
policy the deployed app has.

Screenshots of every screen, dark and light, are written to `test-results/screens/` on a normal run.
To rewrite the committed ones in `docs/design/web/screens/`:

```sh
UPDATE_SCREENSHOTS=1 npm run e2e -- --trace off
```

## Deployment (Vercel)

Live at https://grit-jet.vercel.app (updates automatically from pushes to `main`; other branches get a private preview build).

- Root directory: `web/`
- Build command: `npm run build`
- Output directory: `dist`

For each update, bump `version` in `package.json` and `versionName`/`versionCode` in `../app/build.gradle.kts`
together. The Settings line shows the version and the deploy's short commit id (`VERCEL_GIT_COMMIT_SHA`).

`vercel.json` sets the Content-Security-Policy (`default-src 'self'`), the daily backup clean-up cron, long caching for hashed assets,
and `no-cache` for `index.html` and `sw.js`, so a new version is found at the next visit. Routing is by
URL hash, so no rewrites are needed. Passkeys belong to the hostname: set App lock up again after
moving to the final address.
