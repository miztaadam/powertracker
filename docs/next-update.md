# Grit — running release notes & decisions

Earlier notes (v1.0 through v1.24, including the original product requests and early owner decisions) are archived verbatim in [`docs/archive/next-update-1.0-to-1.24.md`](archive/next-update-1.0-to-1.24.md).

> **Fix-forward rule (1.17+):** Never roll the web app back below 1.17; fix forward instead. Older copies can misread newer IndexedDB schemas (full details in [`docs/archive/next-update-1.0-to-1.24.md`](archive/next-update-1.0-to-1.24.md), search "fix forward").

## 1.25 (2026-11-28, branch `feat/mode-switch-redesign`): forged iron hammer & pump animations + single-sided ("one side at a time") sets, both apps
- **Mode-switch animations (Android + Web):** upgraded Powerlifting's Hammer Drop (forged iron hammer, molten rune glow, shockwave & cracks) and Bodybuilding's Pump (lub-dub double-beat heartbeats & surge glow), keeping the original sound files (`grit_hammer_drop`, `grit_pump`) and exact impact/beat/vibration timings untouched.
- **Single-sided ("One side at a time") set tracking (domain + Android + Web):**
  - Offered in the ⋮ menu on unilateral-capable machines, cables, dumbbells, kettlebells, and custom accessories, and remembered per exercise.
  - Logs Right side first (no rest timer), then Left side (saves as 1 set with both halves in `splitSides` and starts the normal rest timer).
  - Primary set fields (`weightKg`, `reps`, `rpe`, `failed`) store the weaker side via `SingleSided.weaker`, so Coach and Progress only bump weight once both sides hit the target.
  - Set rows display the compact `R … · L …` breakdown under the main line.
- **Database & Backup version 8 (both apps):** Room `MIGRATION_7_8` (`exercise.singleSided`, `logged_set.splitSides`), Dexie schema v8, and Backup format v8 (omitting `singleSided` when false and `splitSides` when absent; v7 files restore cleanly; v7 readers reject v8 as too new).
- **Owner previewed on iPhone** via Vercel preview branch and approved ("works great, lets do it").

## 1.26 (2026-11-28, branch `feat/polish-and-insights`): UI polish & training insights, both apps
- **Today UI & feel (Android + Web):**
  - **PR celebration moment:** logging a new PR sweeps a molten-gold shimmer across the set row and pops a **PR** badge (including on iPhone where `navigator.vibrate` is unavailable).
  - **Rest timer final-10s & ready pulse:** subtle breathing glow during the last 10 seconds ("Almost up") and green ready pulse at `0:00` ("Ready").
  - **Workout progress strip:** slim progress bar above Today's exercises showing `done / planned sets`, turning green on completion.
  - **Quick-edit a logged set:** tapping a logged set opens weight/plate, reps, and RPE inputs with a **Save** button alongside Keep and Delete set.
  - **Upgraded plate visual:** metallic sleeve sheen, machined top-edge plate highlights, micro weight labels (`25`/`20`/`15`/`10`), and slide-on animation.
- **Coach & Progress insights (domain + Android + Web):**
  - **Left vs. Right side balance (`SideBalance`):** compares average left/right rep gaps across the last 3 sessions per single-sided exercise and renders a **Side balance (L / R)** card on both Bodybuilding and Powerlifting Progress.
  - **Weekly muscle-group volume heat map:** color-coded weekly volume bar (`low` / `mid` / `hit` / `high`) inside each body-part row on Bodybuilding Progress.
  - **Upgraded session recap (`SessionRecapMath`):** Finish summary card now also displays **Total tonnage**, **PRs hit**, and **Session duration** (and preserves tonnage & PRs across app reloads).
- **Database & Backup:** unchanged (v8); zero schema migrations.
- **Owner previewed on iPhone** via Vercel preview branch and approved ("all good, lets do it").

## 1.26.1 (2026-11-28, branch `feat/android-polish-parity`): Android visual polish parity + web CI layout fixes
- **Android Today visual parity with Web:**
  - **PR celebration (`SetRow.kt`, `ExerciseCard.kt`):** added the one-shot molten-gold shimmer sweep across the set row and crisp **PR** badge pop when a newly logged set achieves a PR.
  - **Rest timer glow & ready pulse (`RestTimerBar.kt`):** added the subtle breathing accent glow in the final 10 seconds ("Almost up") and the green double-pulse + glow at `0:00` ("Ready").
  - **Barbell plate labels & slide-on (`PlateStrip.kt`):** added micro weight labels (`25`/`20`/`15`) locked to the bar's physical size (safe at 2× font scale) and the staggered slide-on animation.
  - All three animations respect Android's reduced-motion setting (`LocalMotion`).
- **Web layout & browser test fixes (found by CI):**
  - **Finish summary grid at 320 px / 200 % text (`today.css`):** `.today-summary-grid` now uses `auto-fit` so Volume / Duration / New PR tiles stack cleanly instead of overflowing or overlapping on narrow screens at large text.
  - **Landscape bottom-row ⋮ menu (`Menu.tsx`):** flips above its button if scrolling down hits the bottom of the screen and would still clip behind the rest bar.
  - **Stale e2e expectations (`backup.spec.ts`, `plates.spec.ts`):** updated backup round-trip check to version 8 and Lat pulldown menu check to include "One side at a time".
- **Database & Backup:** unchanged (v8); zero schema migrations.

## 1.27 (2026-11-29, branch `feat/gym-qol-and-assisted`): Swap for today, BW/DB/Assisted labels, Today Exercise history, and Assisted-machine tracking (both apps)
- **Swap for today (`TodayScreen`, `ExerciseCard`, `SkipToday`, both apps):** planned exercises with no sets logged offer **Swap for today** in the ⋮ menu; picking a replacement skips the original for today (`BUSY`) without touching the weekly plan, adds the substitute to today's session, and opens it.
- **Exercise history from Today (`AppShell` / `App`, `TodayScreen`, `SkipToday`, both apps):** every exercise's ⋮ menu on Today offers **Exercise history**, opening its full history screen and returning straight to Today on Back.
- **Bodyweight, Dumbbell & Assisted labels (`LoadStyle` / `loadStyle.ts`, `SetRow`, `ExerciseCard`, both apps):**
  - Bodyweight-first exercises (e.g. Chest dip, Pull-up) display `BW` for `0` kg and `BW + X` for added weight, with the hint `"0 = bodyweight, or enter added kg"`.
  - Dumbbell-first exercises show `"Weight per dumbbell (each hand)"`.
  - Assisted exercises (e.g. Assisted dip, Assisted pull-up) display `X assist` (or `plate X assist`) and `"Assistance weight · less is stronger"`.
- **Assisted-machine progression & PR tracking (`AssistedMath` / `assisted.ts`, `TodayViewModel` / `useToday.ts`, `ProgressViewModel` / `useProgress.ts`, both apps):** lower assistance weight (or equal weight with more reps) counts as a new PR and "going up" on Bodybuilding Progress, and earned coach progression bumps lower the assistance target instead of raising it.
- **Database & Backup:** unchanged (v8); zero schema migrations.

## 1.28 (2026-11-30): a lagging body part's card offers a selection of exercises (both apps)
Asked for by the owner on 2026-11-30, passing on a user's request: "a selection of accessories is offered when a body part is lagging behind rather than just one"; owner: "Dive in".

**What the lifter gets (both apps), on Coach, bodybuilding side, after a check-in marks a body part as lagging:**
- **Where the coach would add a new exercise, the card now lists up to three to choose from.** It reads "Add one of these on Wednesday, 3 × 8–12 @ 8", then the body part's weekly sets before and after, then one button per exercise ("Add Lateral raise", "Add Cable lateral raise", "Add Seated lateral raise"), then Dismiss. The one tapped is added on that day with those sets and reps; the others are not.
- **The coach's own pick is first.** The others are taken for variety: first an exercise that works the body part a different way (a fly beside a press), then one done with different equipment (a cable beside a dumbbell), then the next best.
- **Only exercises that fit are offered:** for that body part, not already in the plan, done with equipment the plan already uses, and keeping every body part they work at 20 sets a week or under.
- **The list follows the plan.** Add one of them on the Plan tab and it leaves the card; with one left, the card is the one-exercise card it always was ("Add X on Wednesday…", Add to plan).
- **Cards made before 1.28 get the list too.**

**What did not change:**
- **Where the coach's answer is "add a set" to exercises already in the plan, there is still no list.** That rule comes first, as before: more sets on what is already done, and a new exercise only when none of those can take one.
- The powerlifting side's stall and weak-point cards, and the swap and skip cards, are as they were.
- **No stored data and no backup change.** The list is worked out from the plan when the card is drawn (`PhysiqueCoach.moreWorkChoices`) and stored nowhere, so the backup stays version 8 and an older copy of the app reads everything as before.

**Decided while building, told to the owner with the pictures:**
1. **Three at most** (the swap card's number), in the stuck exercise's look: one button each.
2. **With only one exercise that fits, the card is unchanged.**
3. **A tap on an exercise that no longer fits** (the plan changed between the card being drawn and the tap) adds nothing, says "Your plan has changed since; nothing was added", and the card stays with its list as it is now.
4. **No list when the coach's own pick could not be added** (it is in the plan by now, its day is full, or it would pass 20 sets a week): the card stands as before and applying it says why.
5. **The numbers behind it are the designer's, not sourced** (three choices; variety by kind, then by equipment), as the rest of this coach's numbers are but the weekly ceiling.

**Also in this release, no app change:** the Android screenshots in `docs/design/screens/` are re-shot. 56 of them had been left as they were in 1.24 by the 1.25, 1.26 and 1.27 releases (Today, Progress, the plate sheet, the guide; the Settings pictures still said 1.24).

**Baseline before the work, on 1.27 as published (`c4a1371`):** CI passed there (Kotlin, web, both browser passes). The timing checks, which CI does not run, were run here three times on a clean copy: 6 of 6 each.

**Checked on the branch, 2026-11-30, commit `e474a66`, one round with nothing running beside it, all passing:**
- Kotlin: shared rules 1033 (JVM) and 1086 (as JavaScript); Android app 1203 (1 skipped, as before); the generated web copy of the shared rules is up to date.
- Web: type check; unit tests; the build.
- Browser tests as an iPhone: 539 passed, 12 skipped (as before), none left unrun. As an Android phone (CI's list): 271 passed, 12 skipped.
- The timing checks, three runs: 6 of 6 each time.
- **Caught on the way, by tests that were already there:** on the web the card's own "Add to plan" passed the tap itself along as if it were a choice, so nothing was added; five existing tests failed until it was fixed.
- **Not checked:** a real phone; real Safari; CI on this branch.

**After that round, Android app only (commit after `daf9dc8`): a button that names an exercise shows the name whole.** Found by the review before the report, then measured: the selection's buttons, and the stuck and skipped cards' "Swap for …" buttons that were there before, held their label to one line. With the catalogue's longest names, "Swap for Cable overhead triceps extension" showed "Swap for Cable overhead triceps" on a phone 360 dp wide at the usual text size, and "Add Cable overhead triceps extension" lost its last word at 320 dp, and at 411 dp at 1.3× text. The three cards' buttons now wrap. `CoachButtonsFitTest` draws each card with the three longest accessory names at 320, 360 and 411 dp, each at 1×, 1.3× and 2× text, and asks for every text whole; it failed on each case above before the fix. All 1206 Android tests pass with it (1 skipped) and no committed Android picture changed. The web's buttons wrap by themselves (its narrow-screen tests draw these cards with long names). **The full round above predates this fix:** the Android tests were run again after it; the round on merged main at publish covers everything.


**Published 2026-12-01 together with 1.29, on main as `0972a57`:** the results are at the end of the 1.29 entry.

## 1.29 (2026-11-30): working around an injury (both apps)
Asked for by the owner on 2026-11-30, passing on a user's request: "being able to tell the app you have an injury that needs to be worked around would be useful". The plan put to the owner was five lines (mark a body part; the app knows which joints each exercise loads; it holds the weight on those and marks them; the coach suggests nothing that loads it; a way to swap round it). Owner: "Dive in, I like the attention to which joints it loads it would be ideal if it could be factored in", then "Perfect let's go".

**What the lifter gets (both apps, both sides):**
- **Settings has an Injuries section:** eight body parts (Neck, Shoulder, Elbow, Wrist, Lower back, Hip, Knee, Ankle), each a chip to tap on and off, any number at once. Under them: "Mark a body part you need to work around. The coach stops raising the weight on exercises that load it, marks them on Today and Plan, and suggests none of them. This is not medical advice: for an injury, check with a doctor or physiotherapist."
- **The app knows which of those each exercise loads.** All 225 catalogue exercises are listed with their joints in `docs/library/joints.md` (generated; the rule is `JointLoad` in `domain/`). A lifter's own exercise is judged from its muscles and its name.
- **Today:** an exercise that loads a marked body part says "Loads your shoulder · weight held" under its name on its open card, and has a "Loads your shoulder" label on its folded row. **Its target is last time's weight, not more**, for as long as the mark is on (a pain skip did this for one session; an injury does it until it is taken off). On the bodybuilding side the reps to beat still go up within the range; the weight does not.
- **Plan:** such a row has "LOADS YOUR SHOULDER" over its name (and a screen reader hears it with the row). An accessory that has something else for the same body part that loads none of the marked parts has a new menu item, **Swap to work around it**: a sheet lists those exercises, one "Swap for …" button each, and the one tapped takes its place on every day of that side that has it, sets and reps kept. A main lift is never swapped out.
- **Coach:** one card per marked body part, over the advice: "Working around your shoulder", what in the plan on this side loads it ("2 exercises in your plan load it: Bench and Cable overhead triceps extension. Their weight is held, and the coach suggests nothing that loads it. To swap one, open its ⋮ menu on Plan. For an injury, check with a doctor or physiotherapist."), and one button, **Healed**, which takes the mark off. It is not a suggestion: the count over the feed leaves it out and it has no Dismiss.
- **The coach suggests nothing that loads a marked part:** a lagging body part gets no extra set on, and no new exercise from, what loads it (1.28's selection leaves those out too); a stuck exercise's and a skipped exercise's "Swap for …" lists leave them out; a held exercise gets no "stuck" card; a held main lift gets no stall or weak-point card; and a stalled lift that is not itself held is given no accessory that loads a marked part (a stalled squat with the wrist marked gets the pause squat and the split squat, not the front squat).

**The rule for which joints an exercise loads, in one place (`JointLoad`):** a main lift or a variation of one takes its lift's set; any other exercise starts from the joints its listed muscle groups move; then corrections by the kind of movement its name gives (a press bends the elbow and pushes through the wrist, a squat or lunge bends the ankle under load, a hip hinge loads the lower back, and so on); then a few one-offs. **This is the designer's rule, not a sourced one, and it is not medical advice.** The muscle-group table was checked against ExRx.net's joint pages only as a search engine summarised them on 2026-11-30; the pages themselves could not be opened from the build machine, so nothing is recorded as a source read. The mark says where an exercise puts load; it never says an unmarked exercise is safe for an injury, and every screen that mentions an injury ends with the form guides' own line about a doctor or physiotherapist.

**Decided while building, told to the owner with the pictures:**
1. **The way round an exercise is on Plan (the row's menu), and Coach has one card per body part, not one per exercise.** The plan put to the owner said the coach would offer the swaps; with several marked exercises that was a wall of cards saying the same thing.
2. **No backup version change** (the first plan said there would be one). The marks are one more setting, written to the backup only when there are any, and the backup's settings have ignored keys they do not know since 1.7: the backup stays version 8, a 1.29 backup with marks restores on an older copy with everything but the marks, and a backup with no marks is byte for byte what 1.28 wrote. The web database is unchanged too (settings are rows by name).
3. **Marking or unmarking works today's targets out again.** A target already worked out for today is otherwise kept, so the open ones are forgotten when the mark changes; one the lifter has already applied stays.
4. **Cards made before the mark are read around it:** a "Swap for …" list loses what loads the marked part, and a card with nothing left to offer is not shown while the mark is on. A stalled lift's card adds its accessories together, so it is shown whole or not at all: with one accessory that loads a marked part it is not shown. A weak-point card for a lift that loads a marked part is not shown either. Each comes back when the mark is taken off.
5. **A body part with nothing in the plan that loads it still has its Coach card** ("Nothing in your plan on this side loads it…"), so Healed is always one tap away and the lifter can see the mark is on.
6. **More than one part marked:** the mark names each one the exercise loads ("Loads your shoulder and elbow"), a swap must avoid all of them, and each has its own Coach card.

**Limits, said to the owner in the report before publishing:**
- **Only the coach's own suggestions leave out what loads a marked part. The lists the lifter picks from do not:** Today's "Swap for today" (1.27), the exercise picker, the templates and the plan builder show every exercise, with no mark in the list. What is picked is marked like anything else once it is in the plan or on Today, and its weight is held. So "suggests none of them" in Settings is about the coach's cards, not these lists.
- **Held, not lowered.** The app does not take weight off or shorten the range of motion for an injury; it stops adding. Lowering it is the lifter's (or their physiotherapist's) call, typed in as always.
- **The deload signals do not know about injuries.** A run of hard sessions on a held lift can still bring a deload card.
- **Android, in theory: a mark switched and switched straight back, faster than the open Today screen reads the first change, leaves Today without its "Suggested" chips** until the plan, a setting or the day changes or the app is reopened (the weight fields still show last time's weights; nothing is raised). Not seen in any test; it follows from the marks and the targets being in two stores there.
- **The eight parts are all there is:** no left and right, no upper back, no hand or foot, and no note of what the injury is.
- **Nothing here was checked on a real phone or in real Safari.**

**Caught on the way by the new small-phone tests, and fixed:**
- Android, 320 dp phone at the largest text: the label on a folded Today card was cut to "Loads your". It wraps now (a label of several words gets a rounded box instead of the capsule).
- Web, 320 px at 200 % text: the same label ran off the screen, and the swap sheet's buttons ran off its edge. The label is now a part of its own in the row and wraps; the sheet's buttons show a long name whole on any phone.
- Web, an ordinary phone with three parts marked: Plan's mark ("Loads your shoulder, elbow and wrist") ran past its narrow column. It wraps.

**Caught by the feature's own tests before release, and fixed:**
- **Android: one mark taken off and another put on quickly could leave a raise on an exercise that loads the newly marked part.** Today's coach pass for "nothing marked" was still running when the second mark was stored; it stored its targets after the app had forgotten today's, and the next pass kept them. Seen first as a test that failed one run in two, then reproduced on purpose by holding the pass's write back (`today_aPassStillRunningWhenTheMarksChange_leavesNoTargetOfItsOwnBehind`): the squat read "Loads your hip · weight held" and suggested 105. The pass now forgets today's open targets itself whenever the marks differ from the ones the last pass read. With the fix the tests passed 8 runs of 8; without it both fail. The web app reads the marks and stores the targets in one database transaction, and marking is one too, so it has no such gap; a quick-toggle test was added there all the same.
- **A test that checked nothing:** the first test of "a stalled lift gets no accessory that loads a marked part" used the deadlift, whose accessories load only what the deadlift loads, so its loop ran over nothing. Of the 30 accessories in the stall table one loads a part its lift does not (the front squat's rack position, the wrist). The test now uses that case, and the rule was changed from "no card" to "the card without that accessory".

**Found and not fixed (it was there before 1.29):** on a 320 dp Android phone, Settings' seven weekday chips are too narrow for their names: "Mon" shows as "M" at the default text size. The plan builder and the templates use a shared row that goes to two rows when the names do not fit; Settings has its own. Tried in Settings, the shared one fixed the default and 1.3× sizes; at 2× it still cut "Mon" to "Mo" there (the builder itself is tested at 1.3× only, and was not tried at 2×). The change was taken out again and left for a task of its own. 1.29 touched nothing in Settings but the Injuries block (`git diff v1.28-ready` on `SettingsScreen.kt`).

**New tests:** shared rules `JointLoadTest` (12), `InjuryCoachTest` (16), `JointsDocTest` (the table is up to date); bridge and storage tests on both apps (settings, backup with and without marks, unknown names dropped); Android `InjuryTest` (8, the view models, one of them the quick-toggle gap) and `InjuryScreensTest` (9: the four screens, the real Settings screen storing a mark, and at 320 dp at 1×, 1.3× and 2× text every text whole on Plan, the swap sheet, Today and Coach, and each injury chip and the note whole on Settings); web `Injuries.test.tsx` (8), two in `SettingsScreen.test.tsx`, and the browser spec `e2e/injuries.spec.ts` (6: the whole story from the Settings chip to Healed, the pictures in both themes, three parts marked on an ordinary phone, and 320 px at 200 % text), which also runs in CI's Android-phone pass. New pictures on both apps: `settings-injury`, `today-injury`, `plan-injury`, `plan-injury-swap`, `coach-injury`, dark and light.

**Results, on the branch (commit `1e1a151`, 2026-12-01; nothing published):**
- Shared rules: 1062 tests on the JVM and 1115 as JavaScript, all passed. Android: 1231, all passed (1 skipped, as before). The web's copy of the rules is up to date (`checkWebDomain`).
- Web: typecheck and build clean; 1778 unit tests in 102 files passed; all browser tests as an iPhone, 545 passed and 12 skipped (the same 12 as before); the Android-phone pass, 277 passed and 12 skipped; the timing checks alone, three runs, 6 of 6 each.
- CI on the branch at the same commit: green (run 46543546968).
- After that round one case was added to `InjuryCoachTest` (a stall card stored before the mark is hidden and no second one is made beside it; the coach's "not while one is open" rule already saw to it) and these results were written. That test was run on its own and passed; nothing the apps run changed after the round.
- **The pictures:** the six Settings pictures of each app were re-shot for the version, and the ten injury pictures of each app are new. The web's re-shoot also redrew `today-bodybuilding` (dark and light) scrolled 7 px further; three more takes of that one test gave three different files, so it is a picture that does not hold still, not a change, and the committed ones were kept. Eight more differed by a handful of pixels and were kept as committed too.
- **Not checked:** a real phone, real Safari, a screen reader. The phone check is item 10 in `README.md`.

**Published 2026-12-01 (owner: "Publish"), 1.28 and 1.29 together, on main as `0972a57`** (a `--no-ff` merge of the branch at `0964b78` onto main's `c4a1371`; its tree is the branch's). 1.28 was never published on its own: the live site went from 1.27 to 1.29.
- **Checked on merged main before the push:** shared rules 1062 and 1115; Android app 1231 (1 skipped); the generated web copy up to date; web type check, 1778 unit tests, build; browser tests as an Android phone 277 passed, 12 skipped; the timing checks alone 6 of 6, three times.
- **The full browser pass as an iPhone was run twice.** The first run: 542 passed, 12 skipped, **2 failed and 1 did not run**, all three of them timing checks at the tail of the run: the picker with a few hundred exercises opened in 124 ms (limit 100), and the cold mode-switch pump drew 62 frames (floor 63). No behaviour test failed. The session's machine had been replaced since the branch's round (uptime under an hour, a different kernel) and was slower: the pass took 20.6 minutes against 13.9, and the cold pump drew 73 to 75 frames alone where the old machine drew 79. The same timing checks run alone straight after, as `CLAUDE.md` says to run them, passed three times of three, and the code was what had passed the full pass on the branch (only a shared-rules test and these notes differ). The second run of the full pass, with nothing else running: **545 passed, 12 skipped, none failed**. Pushed after that. No test, limit or retry was changed.
- **The live site, checked after the push:** `/` names `assets/index-Z3F-2CyN.js`; that file holds "1.29.0", "Add one of these on" (1.28), "Swap to work around it" and "Working around your" (1.29), and no "1.27.0"; `/sw.js` lists it and is served with `cache-control: no-cache`.
- **Android:** `./gradlew :app:assembleRelease` wrote `app-release-unsigned.apk`, versionName 1.29, versionCode 49 (unsigned, as always).
- **Not checked:** a real phone, real Safari, and an installed 1.27 updating to 1.29 on a phone. CI on main was started by the push.
- **Left with the owner:** `exrx.net` is still in the cloud environment's allowed sites (the owner said to remove it; the approval card for the removal came back declined). "Add a set" cards stay without a selection (owner: "No"). The weekday chips cut on a 320 dp Android phone (above) are fixed in 1.30.

## 1.30 (2026-12-01, branch `release-1.30-polish-and-harness`): agent harness, docs gardening, mobile feel & interactive charts (both apps)

**Repo harness, cloud setup & docs gardening:**
- Added root `AGENTS.md` map, `docs/ARCHITECTURE.md`, `docs/PLANS.md`, `docs/QUALITY_SCORE.md`, `docs/exec-plans/`, and repo-scoped `.agents/skills/verify/SKILL.md` and `.agents/skills/garden/SKILL.md`.
- Added zero-dependency shift-left web linter (`web/scripts/lint.mjs`, wired to `npm run lint` and CI) checking offline-only privacy, `historyCloses.ts` navigation invariants, gated `:hover`, `100vh` avoidance, `transition: all`, viewport zoom accessibility, and dead `eslint-disable` comments.
- Added idempotent `.agents/environment.json` (Android SDK 37 + `web` deps) and project-scoped `/home/antigravity/env-setup.sh` (also syncing safe GEMSKILLS UI/UX skills `emil-design-eng`, `animate`, `gestures`, `mobile-native`, `impeccable`; omitted `design-taste-frontend` due to a Critical security flag on skills.sh).
- Gardened stale docs: updated `web/README.md` deployment status, archived v1.0–v1.24 release notes into `docs/archive/next-update-1.0-to-1.24.md` (preserving the 1.17+ fix-forward rule pointer at the top of `docs/next-update.md`), marked `docs/handoff-2026-11-24.md` historical, reconciled `docs/polish-audit-2026-11-24.md`, and updated `docs/design/DESIGN.md`.

**What the lifter gets (both apps; backup format unchanged at version 8):**
- **Interactive Progress charts (both apps):** tapping or dragging across the Weekly best e1RM chart (and Bodyweight chart) tracks the nearest data point with a hairline cursor and active dots, showing that point's exact date and per-lift values in the legend; releasing a drag or tapping the same point again returns to latest, without interfering with vertical page scrolling.
- **Native-feel bottom sheets & touch polish (web):** all bottom sheets (`Dialog` `variant="sheet"`: Form guide, RPE guide, Injury swap, Muscles picker, Plate count, Skip today) now support 1:1 drag-to-dismiss with velocity threshold, linked scrim fade, and iOS sheet easing (`cubic-bezier(0.32, 0.72, 0, 1)`), while keeping scroll-vs-drag arbitration, reduced-motion, Escape, and iPhone/Android Back behavior intact. Added `overscroll-behavior: none` on `html`, prevented accidental long-press text selection on buttons, added press/active feedback on `.settings-link`, `.tpl-row`, and `.bb-row`, made `ModeSwitchOverlay.css` light-scheme aware, and gated `TodayScreen` smooth-scroll on reduced motion.
- **Narrow-phone Settings fix (Android):** Settings now uses the shared `WeekdayChips` row, generalized to pick the widest column count (7 / 4 / 3 / 2 / 1) that keeps every weekday label whole at any text scale; `SegmentedChoice` now has a full 48 dp touch target (matching web) and wraps cleanly at extreme 2× text without starving short options; Export/Restore backup buttons wrap cleanly at 2× text; the entire Android Settings screen is now verified whole at 320 dp across 1×, 1.3×, and 2× text sizes.
- **Polish audit fixes (both apps):** Android `TodayDialogs` bodyweight/number entry now matches web's strict format check and inline range error text; Android Settings Guide row uses `pressClickable`; Android Settings write handlers catch errors instead of crashing; Android `SectionHeader` drops redundant `statusBarsPadding()`; Android & web scroll animations respect reduced motion; Android Plan gates "Known bests" on `state.loaded`, preserves archived exercise names on Edit, and Android Exercises hides its count eyebrow until loaded; web Plan Add keeps the form open on failed save, web Plan Builder disables controls while saving, web Today resets in-memory local state on backup restore, both apps singularize `"1 set"`, and a stray curly apostrophe in `guideLabels.ts` was fixed.

**Verification (on branch `release-1.30-polish-and-harness`, nothing published):**
- **Shared rules (`domain/`):** 1,062 JVM tests and 1,115 JS/Node tests passed (`:domain:allTests`), 0 failed, 0 skipped; `:domain:checkWebDomain` passed (generated web copy is up to date; `domain/` itself had no code edits).
- **Android (`app/`):** all 1,232 tests across all 92 test classes (100% of `app/src/test`, run in non-overlapping package batches on this 2-core VM) passed: **1,231 passed, 0 failed, 1 pre-existing skip** (includes expanded 320 dp full-Settings coverage at 1×/1.3×/2× in `InjuryScreensTest` and new `lineChart_tapInspectsPoint_andSecondTapClears` in `ChartsDrawInTest`).
- **Web (`web/`):** `npm run lint` (0 issues), `npm run typecheck` (clean), `npm run build` (clean, 27 PWA precache entries), Vitest unit suite (**1,781 tests across 102 files passed**; 1,780 passed on the full run, then fixed 1 async focus timing assertion in `PlanScreen.test.tsx:842` and re-ran `PlanScreen.test.tsx` 48/48 passed).
- **Web browser tests (Playwright, pre-installed Chromium, `--trace off`):**
  - iPhone emulation (`--project e2e`): **86 passed, 0 failed** across 9 targeted specs covering all changed areas (`backCloses`, `backClosesIphone`, `injuries`, `library`, `plan`, `press`, `progress`, `smoke`, `today`, including new chart point-inspection and sheet drag-to-dismiss tests).
  - Android-UA pass (`E2E_UA=android`): **46 passed, 0 failed** across `backCloses`, `injuries`, `library`, `plan`, `progress`.
  - `@speed` timing checks (`--project=speed --no-deps`): **4 of 6 passed** on this 2-core VM (`guide`, `picker`, `picker 475 rows`, `Exercises tab thumbnails`); 2 missed on software rendering (`browsing by muscle` 101 ms vs 100 ms limit; cold `modeSwitch` pump 50 frames vs 63 floor). No timing limits were relaxed.
- **Screenshots:** updated Android Settings + `SegmentedChoice`/`WeekdayChips` shots (`docs/design/screens/`, 16 files) and Web Settings shots (`docs/design/web/screens/`, 8 files) and visually inspected key screens; non-Settings web screenshot jitter was reverted.
- **Not checked:** a real Android phone or iPhone, real Safari, a screen reader, CI on this branch, and the remaining unrun Playwright specs beyond the 9 iPhone / 5 Android-UA specs above (full 545-test iPhone / 277-test Android-UA sweeps and clean `@speed` runs should be run before publishing).

**Published 2026-12-02 (owner: "publish"), on `main` as `583ca61`** (a `--no-ff` merge of `release-1.30-polish-and-harness` at `980fbec` onto `main`'s `311632b`; its tree is byte-for-byte identical to `980fbec`).
- **Checked on merged `main` before the push:**
  - **Shared rules (`domain/`) & Android (`app/`):** same exact tree as `980fbec` (`git diff 980fbec main` empty), where `:domain:allTests` (1,062 JVM + 1,115 JS) and all 1,232 Android tests across all 92 classes (1,231 passed, 0 failed, 1 pre-existing skip) passed; re-verified `:domain:checkWebDomain` on merged `main` (passed).
  - **Web (`web/`):** `npm run lint` (0 issues), `npm run typecheck` (clean), full Vitest suite (**1,781 tests across 102 files passed**, 0 failed), `npm run build` (clean, `dist/assets/index-DCzC6MxG.js`, 27 PWA precache entries).
  - **Full browser pass as an iPhone (`--project e2e --trace off`, all 37 spec files):** **541 passed, 12 pre-existing skipped, 0 failed** (541 + 6 `@speed` = 547, matching v1.29's 545 + 2 new v1.30 browser tests).
  - **Full browser pass as an Android phone (`E2E_UA=android`, all 17 CI specs):** **279 passed, 12 pre-existing skipped, 0 failed** (matching v1.29's 277 + 2 new v1.30 tests).
  - **Timing checks (`--project=speed --no-deps --trace off`) on this 2-core cloud VM:** **5 of 6 passed** (`guide`, `picker`, `picker 475 rows`, `browsing by muscle`, `Exercises tab thumbnails`). `modeSwitch` Pump drew **45 frames** (floor 63); verified directly against already-published v1.29 (`311632b`) on the same 2-core software-composited VM, which also drew **45 frames** (zero regression). No timing limits were relaxed.
- **The live site, checked after the push (`https://grit-jet.vercel.app/`):** `/` names `assets/index-DCzC6MxG.js` and `assets/index-b3gb26N_.css`; `assets/index-DCzC6MxG.js` holds `"1.30.0"` and no `"1.29.0"`; `/sw.js` lists `assets/index-DCzC6MxG.js` and is served with `HTTP/2 200` and `cache-control: no-cache`.
- **Android:** `./gradlew :app:assembleRelease` wrote `app/build/outputs/apk/release/app-release-unsigned.apk` (3.4 MB, `versionName` `1.30`, `versionCode` `50`, unsigned as always; used Google's Maven Central mirror via a one-off init script because `repo.maven.apache.org` returned HTTP 429 to this cloud IP for `compose-group-mapping:2.4.21`).
- **Not checked:** a real iPhone or Android phone, real Safari, a screen reader, and an installed 1.29 updating to 1.30 on a phone. GitHub Actions CI run `46916494167` on `main` started on push.


## 1.31 (built and checked 2026-12-04, not yet published, branch `ccr-2f9842b5-owq43n`): cloud backup with a recovery code (both apps)

Spec: [`docs/superpowers/specs/2026-12-03-cloud-backup-design.md`](superpowers/specs/2026-12-03-cloud-backup-design.md). Plan: [`docs/exec-plans/2026-12-04-cloud-backup.md`](exec-plans/2026-12-04-cloud-backup.md).

**Owner decisions (2026-12-03 and 2026-12-04):**
- Cloud backups for the owner and friends, **without accounts**: each phone has a recovery code; backups are encrypted on the phone with it (approach B of three; A was the phones' own backups, C was A then B).
- Backup **starts automatically**; the code is shown at first launch.
- No spare phone: the release's phone checks use throwaway copies (a Safari tab on the iPhone, Chrome on the Android phone) and never restore into a real app.
- Approved on Vercel: the storage, the clean-up secret, a rate-limit rule if the plan has one, and a preview bypass key for testing.
- This ends "nothing leaves the phone" for backups only (encrypted, to Grit's own Vercel project).

**Hosting check (2026-12-04):**
- Vercel team "AFen", **Hobby** (free) plan (owner). Project `grit`, framework Vite, functions supported (`LAMBDAS` deployments), region `iad1`.
- Created a **private** Blob store `grit-backups` (`iad1`), connected to `grit` for Production, Preview and Development (`BLOB_READ_WRITE_TOKEN`).
- Added `CRON_SECRET` (sensitive; Production and Preview) for the daily clean-up.
- Generated a "Protection Bypass for Automation" key for preview smoke tests. It is not in the repository; the owner can revoke it in the project's Deployment Protection settings.
- This cloud environment's network now also allows the branch's preview address, `grit-git-ccr-2f9842b5-owq43n-af-en.vercel.app`.
- **No Firewall rule was added.** The project has no custom firewall configuration. The server's own limits (12 uploads an hour per backup, 50 new backups a day) stand in for it.
- **Not confirmed:** the Hobby plan's Blob allowance (storage and operations each month) and what happens when it is used up. Neither the documentation search nor the API showed numbers. Billing is reported as not found for the team.

**Server check on the branch preview (2026-12-04, commit `ff18301`):** with a throwaway code and a fake encrypted file, through the preview bypass key:
- every answer matched the plan's Server API table: an unknown backup 404; upload 200; list 200; download 200 with the same bytes; a wrong key 404; no `X-Grit-Api` 426; takeover 200; then the old device's upload 409 and the new device's 200; a body that isn't an encrypted envelope 400; delete 200; then list 404;
- every answer carried `Cache-Control: no-store`;
- this proves the functions' imports and the real private Blob store calls work on Vercel.
- **Not checked yet:** the daily clean-up's registration. Vercel registers cron jobs for production deployments only, so it is checked after release.
- **Known limits:** two uploads for the same backup at the same moment can lose one manifest update, and on a busy day the 50-new-backup cap can let one or two extra through. The apps upload one at a time, so this is accepted.
- A day counter, `preview/meta/new-ids-2026-12-04.json`, remains in the preview area. The clean-up removes such counters after 2 days.

**What the lifter gets (both apps; backup file format unchanged at version 8):**
- **Cloud backup with a recovery code.** Each phone makes a recovery code (`GRIT-` and five groups of five letters and digits) and backs its log up automatically, encrypted on the phone with that code, to Grit's own server on the `grit` Vercel project. No accounts, no email. The server stores only encrypted bytes it cannot read; up to 10 copies are kept, one per day.
- **First launch after the update** (and a fresh install): "Your cloud backup is on" shows the code, with **Save code…** (the share sheet), **I've saved it**, and "Have a code from another phone? Restore from it". It opens after App lock and before the new-user guide. Closed any other way, a Today card "Save your backup code. You'll need it on a new phone." stays until **I've saved it**.
- **Settings, "Cloud backup":** "Last saved today, 18:04" (or "Not saved yet", "Last saved 9 days ago", "Update Grit to keep backing up"), **Show recovery code**, **Restore from cloud backup**, and **Back up automatically**. Turning it off asks "Also delete your backups from the server?" (**Keep them** / **Delete them**). The old Export/Restore buttons stay, under "Backup file".
- **Restore from cloud backup:** type the code (case, spaces, dashes and the look-alikes O/0, I/L/1 don't matter), see "Backup from <date>, <time> · N workouts", **Restore** or **Choose an older copy**. It runs the usual restore (the "too new" refusal, the plans-lost warning, "Replace all data?"). Only after a successful restore does this phone take the code over; the old phone, at its next upload, makes a new code and shows it at its next launch with "Your backup code was used to restore another phone. This phone now backs up with a new code."
- **When it backs up:** after a finished workout (at once), and otherwise at most once an hour when the log changed. Android: in the background with WorkManager (at launch, after Finish, and once a day), waiting for a connection, so nothing is lost if Grit is closed. Web: while Grit is open (at launch, after Finish, when the page is hidden); a pending change goes up at the next launch.
- **When it keeps failing:** after 7 days with something to back up and no success, a Today card "Your log hasn't been backed up for 7 days." with **Try now** and **Export a backup file**. On the web this replaces the 14-day export reminder, which now shows only when cloud backup is off. Android gains the card (it had no reminder). A failure never opens a dialog.

**What changes in what leaves the phone:**
- **Only backups leave the phone.** Since 1.31 each app sends its log, encrypted on the phone with the lifter's recovery code, to `/api/backup/` on Grit's own Vercel project, and nothing else. The backup id and write key go in headers, never in a URL.
- **Android:** the app has the internet permission again, for the backup alone. WorkManager adds `ACCESS_NETWORK_STATE` and `RECEIVE_BOOT_COMPLETED`. Plain-text (non-HTTPS) traffic is forbidden by the network security config. `allowBackup` stays `false` (Google's own app backup stays off).
- **Web:** the Content-Security-Policy is unchanged (`connect-src 'self'`): the calls are same-origin. `src/cloud/api.ts` is the only file allowed to call `fetch` for the network (`npm run lint`); the service worker never serves `/api/`.
- **The server** is `web/api/` (Vercel Functions) with the private Blob store `grit-backups`: production under `prod/`, branch previews under `preview/`, so previews never touch real backups. Limits: 2 MB per upload, 12 uploads an hour per backup, 50 new backups a day. A daily clean-up (Vercel cron, 03:17 UTC, protected by `CRON_SECRET`) deletes backups with no upload for 2 years.
- `CLAUDE.md`, `AGENTS.md`, `README.md`, `docs/ARCHITECTURE.md` and `web/README.md` now say so.

**Known limits (to tell the owner and friends):**
- **The recovery code is the only key.** Lose it and the backup can't be read, by anyone; there is nothing to recover it from. Automatic backup only helps someone who kept their code somewhere other than the phone.
- **On iPhone, clearing Safari's website data** (or Safari removing it) deletes the code together with the log.
- **A restore replaces the whole log** on the phone it runs on, as a file restore does.
- **A takeover's new code shows at the next launch**, not in the middle of use (a background failure never opens a dialog).
- **No locking on the server's manifest and its new-backup counter:** two uploads for the same backup at the same moment can lose one manifest update, and on a busy day one or two extra new backups can slip past the cap of 50. The apps upload one at a time, so this is accepted.
- **An Android attempt that was not forced is not retried soon:** when the launch run or the daily run fails, its retry 30 seconds later counts as a too-early attempt and stops, so the backup waits for the next app start, finished workout or daily run. A finished workout's upload is forced, and waits only for a connection.
- **The Hobby plan's Blob allowance is unconfirmed:** neither the documentation search nor the API showed its storage and operation limits, or what happens when they are used up.
- **Restoring into the Android app itself is not checked on a phone** (no spare phone, and a check must never replace a real log). The shared test vectors (`web/src/backup/__fixtures__/cloud-vectors.json`) are what show that the two apps make and read the same encrypted bytes.

**Phone checks for this release:** README item 10 (the code screen, "Last saved" on each real app), and in `docs/manual-checks.md` four new checks: a throwaway Safari tab makes a backup, a Chrome Incognito tab on Android restores it (always Incognito: a normal Chrome tab shares its log with Grit installed from Chrome), the Safari tab then shows the takeover and a new code, and on the real apps only the non-destructive checks (the code screen appears once, "Last saved", the switch off with **Keep them** stops uploads, a workout finished with no signal goes up later). Never restore a cloud backup into a real app.

**Release steps added for this release (after publish):**
- **The daily clean-up's registration:** Vercel registers cron jobs for production deployments only. After the push to `main`, check in the Vercel project (Settings, Cron Jobs) that `/api/backup-cleanup` is listed at `17 3 * * *`.
- **The server on production:** a `POST` to the live site's `/api/backup/list` with no headers answers 426 with a short JSON error, not the app's HTML page.

**Verification (on branch `ccr-2f9842b5-owq43n`, 2026-12-04, nothing published, run one at a time on this cloud VM):**
- **Versions:** Android `versionName` `1.31`, `versionCode` `51`; web `1.31.0` (`package.json` and both fields at the top of `package-lock.json`). `appVersion.test.ts`: 12 of 12 passed.
- **Shared rules (`domain/`):** `:domain:allTests` (forced to rerun): **1,071 JVM tests and 1,126 JS/Node tests passed**, 0 failed, 0 skipped. `:domain:checkWebDomain` passed (the generated web copy is up to date).
- **Android (`app/`):** `:app:testDebugUnitTest` (forced to rerun): **1,306 tests in 98 classes; 1,305 passed, 0 failed, 1 skipped** (the same skip as before).
- **Web (`web/`):** `npm ci`; `npm run lint` (0 issues); `npm run typecheck` (clean); `npm test`: **1,864 tests in 114 files passed**; `npm run build` (clean, `dist/assets/index-FB0r-GCW.js`, 27 precache entries).
- **Full browser pass as an iPhone (`npx playwright test --trace off`):** **558 passed, 12 skipped (the same 12 as before), 0 failed**: 552 browser tests and the 6 timing checks.
- **Browser pass as an Android phone (`E2E_UA=android`, the 18 spec files in CI's list, including `cloudBackup.spec.ts`):** **286 passed, 12 skipped, 0 failed.**
- **Timing checks alone (`--project=speed --no-deps --trace off`):** **6 of 6 passed** on this 2-core VM, including the mode switch (cold Pump drew 79 frames; the floor is 63). No timing limit was changed.
- **Android release build (`:app:assembleRelease`):** passed with R8 and WorkManager; `app-release-unsigned.apk` is 3.7 MB (3,695,693 bytes); `output-metadata.json` says `versionName` `1.31`, `versionCode` `51`. Unsigned, as always, and not handed over. Its merged manifest's permissions: `INTERNET` (new: the app's own manifest no longer removes it), `ACCESS_NETWORK_STATE` and `RECEIVE_BOOT_COMPLETED` (new: merged in by WorkManager), the app's existing `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`, `VIBRATE`, `WAKE_LOCK` and `USE_BIOMETRIC`, and two from AndroidX libraries, `USE_FINGERPRINT` and `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` (not compared with a 1.30 build); `allowBackup="false"`; the network security config (no plain-text traffic) is set.
- **Screenshots:** the six Android Settings shots and the two Android `settings-cloud-*` shots (they show the Settings version line) were re-shot; only "Grit 1.30" → "Grit 1.31" changed in each. The six web Settings shots came out unchanged: their frame ends above the version line since the Cloud backup section was added. 15 other web shots differed from the committed ones; the six examined differ by a few pixels of scroll position or sub-pixel text (this container never reproduces them byte for byte), and none was committed, since this change touches no screen code.
- Preview smoke test (2026-12-04, commit 90ec117, branch preview serving 1.31.0): all 12 steps answered as the Server API table says — 404 before, upload 200, list, download bytes match, wrong key 404, no api header 426, takeover 200, old device 409, new device 200, junk body 400, delete 200, 404 after. Every answer carried `Cache-Control: no-store`. A throwaway code was used and deleted.
- **Not checked:** a real iPhone or Android phone, real Safari, Grit in a Safari Private tab or a Chrome Incognito tab (the phone checks rely on them), a screen reader, CI on this branch, a 1.30 install updating to 1.31 on a phone, restoring a cloud backup into the Android app on a phone (the shared test vectors stand in for it), the daily clean-up's registration (production only), and the Hobby plan's Blob allowance.
