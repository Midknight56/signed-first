# Gates

Each gate is a plain Node script with no packages. It reads `kit.gates.json` at the app root (or `--root <folder>`),
prints `PASS` or `FAIL` with one line per problem, and exits 0 or 1. Tests: `node --test tools/gates/test/gates.test.mjs`
in hybrid-kit, each with a planted fault that must fail.

| Gate | What it checks |
| --- | --- |
| `billing_gate.mjs` | The Firebase project has no billing linked (`billingInfo`). |
| `model_gate.mjs` | Every model name is on the allow list; the Remote Config country list matches `cloud-regions.json`; `cloud_enabled` defaults to false. A name inside a `chrome://flags/#...` link is a browser setting and is skipped. |
| `secrets_gate.mjs` | No secrets, config files, debug tokens, coding tool files or trace words in the tree or commit messages; no paid plan SDK. |
| `kit_copy_gate.mjs` | The tracked files in `web/kit/` and `android/kit/` match the copies made from `kit-shell.json`'s `kit_commit`. Run from the kit checkout with `--root <app>`. The gate reports the first difference and the total count. |
| `public_text_gate.mjs` | No dash between words and no banned word in public text. |
| `internal_names_gate.mjs` | No internal planning names (plan file names, old working names, planning repo names, work stream names, the contest site) in any tracked file, code included. The private kit skips `docs/` and its INTERFACE.md hand off notes with `internalNamesIgnore`. |
| `release_gate.mjs` | The built release holds no test model and no debug token. |
| Unfilled string slots | layout_gate fails a screen whose text or labels show a `{name}` slot. Screen tests call `assertNoUnfilledSlots` (web `kit/testing`), `UnfilledSlots.assertNone` (Android `a11y`) or `UnfilledSlots.assertNone` (iPhone `HybridKitTesting`) on each screen. |
| `prod_guard.mjs` | Three web builds into a temp folder: production with no `VITE_` value must exit non-zero (the `requireKeys` plugin); production with stand-in `prodGuard.keys` must exit 0 and hold none of `prodGuard.markers`; the app's `prodGuard.testMode` build must hold a marker (the control). release_gate runs it for any app with `web/vite.config.*`, and fails one with no `requireKeys` or no `prodGuard` entry. |
| `submit_ready.mjs` | Read only, run from the kit: for each app in `configs/submit_ready.apps.json`, the live site and privacy page, the judges preview against a build of main (made in a temp worktree with a release copy of the app's env file), the app's Firebase web apiKey in the served bundle, debug tokens in the served bundle, the release APK signature against Firebase, secrets and the session trailer in git, public text, and the app gates. Each check PASS or FAIL with its receipt. |
| `../deploy_preview.mjs` | Not a gate: `node tools/deploy_preview.mjs --only "<app name>"` builds origin/main the same way and puts it on the app's judges preview channel (7 days). It refuses to deploy a build whose scripts lack the app's web apiKey from `configs/<app>/web-config.json`. The release env copy is written only where git ignores it and is deleted right after the build. |
| `layout_gate.mjs` | Every control fits its screen at five phone sizes and one desktop size (needs `layout.routes.json`). Waits only when free memory is under the configured floor. |
| `offline_check.mjs` | After the build: serves it on a free port, loads it once with signal, then loads each `--paths` entry with no signal; each must come from the service worker (built by `web/kit/swBuild.mjs`) and draw `--ready`. `--serve "<preview command with {port}>"`, `--fonts N` (default 1). Stops only its own server. Not run while a game is up. It proves only that each screen draws offline: an app that sends a route elsewhere with no saved data (Highwater sends every route to the tour) needs its own offline e2e test with data loaded. Under Git Bash, set `MSYS_NO_PATHCONV=1`, or `--paths "/"` turns into `C:/Program Files/Git/`. |
| `a11y_gate.mjs` | The same routes at a phone and a desktop size: axe-core (pin `"axe-core": "4.14.0"` in the web folder) with the WCAG 2.0 to 2.2 A and AA rules, every control reached by Tab in page order with a visible focus ring, and each open sheet takes focus, keeps Tab inside, closes on Escape (a route with `"escape": false` has no cancel) and gives focus back to its opener. Every rule fails, `color-contrast` too; a rule is report only only when the routes file names it in `a11yReportOnly`. `--json <file>` saves every fault. Waits only when free memory is under the configured floor. |

## Free memory floor

`game_up.ps1` lists any game or full screen window open now (a game build name such as `-Win64-Shipping`, even with
no window; a Steam, Epic, Xbox or Riot game folder; a window that covers a whole screen). `holdIfGameUp(name)` in
`_common.mjs` runs it for logging, but a game does not stop a gate. Only the free memory floor holds the run: 8 GB by
default, adjustable with `GAME_GUARD_MIN_FREE_GB`. Under the floor it exits 3 with
`<name>: NOT RUN: free memory <free> GB is under the <floor> GB floor`. At or above the floor, a detected game is
reported and the run continues. A game check failure is reported and the memory rule still applies. Game scanning runs
on Windows; the memory floor applies on every platform.

`GAME_GUARD_ALLOW` is read for compatibility but has no effect. Tests can set `GAME_GUARD_TEST=1` and
`GAME_GUARD_TEST_FREE_GB` to provide a memory value without changing system memory.

Call it first in every whole gate (a script that runs all suites) and every script that opens a browser:

```js
import { holdIfGameUp } from '../tools/gates/_common.mjs'; // path from your script
holdIfGameUp('my_gate');
```

In an npm script, put `node ../tools/gates/game_guard.mjs e2e &&` in front of `playwright test` (it runs once,
before Playwright starts its web server). For a direct `npx playwright test`, add `globalSetup: '../tools/gates/playwright_guard.mjs'` to
`web/playwright.config.ts`. It runs once, not per worker; Playwright has already started its web server by then
and stops it on the exit (tested). `layout_gate.mjs` calls it before the memory floor. In a shell: `powershell -NoProfile -ExecutionPolicy Bypass -File
tools/gates/game_up.ps1` exits 1 while a game is up. Test: `node --test tools/gates/test/game_up.test.mjs` (a copy of
node.exe named `KitFake-Win64-Shipping.exe` stands in for the game). Every gate on the PC sees that stand in, so
this file runs alone, after the other test files (`npm test` at the kit root does both, and installs `web/` first
when a clean checkout has no Playwright).

## Paths a gate skips

`secretsIgnore` in `kit.gates.json` lists folders `secrets_gate` does not read.

In hybrid-kit itself the list is `tools/gates/test/` (planted faults), `configs/` (the Firebase config files, on
purpose) and `docs/`. `docs/` holds the lanes' briefs, which name the coding tools. That is fine there: hybrid-kit is
private and `tools/vendor.mjs` copies only `web/src` and `tools/gates`, never `docs/`. App repos do not skip `docs/`:
their docs go public.

`secretsAllowCommits` may list a full or short commit hash with a non-empty `why` to skip that commit's message check.
The gate prints each allowed commit and reason, and fails an entry with a missing reason or a hash outside history.
This list never allows matching file contents or secret files.

## public_text_gate settings

- `publicText`: files and folders to read (default `README.md` and `docs`).
- `publicTextAllow`: quoted names let through, such as another product's setting name.
- `publicTextQuoteSource`: the saved contest rules file (for example `tools/gates/contest/judging-criteria.md`). A
  quote of five or more words that holds a dash passes only when it is in that file word for word, so a judging
  criterion can be quoted exactly ("non-obvious"). The same word outside the quote, or in a quote one word off, still
  fails. A missing file fails the gate.
- `publicTextSkip`: folders not read (default `docs/receipts/`, machine logs).
- `publicTextIds`: names that hold a dash and are not prose, each `{ "text": "PdfBox-Android", "why": "the library name in the licence notices" }`. An entry with no `why` fails the gate. The `projectId` is always one.

Dates and times (`2026-11-17`) and model names (`gemini-3.8-flash`) are let through everywhere.

## layout_gate

Opens every route in headless Chromium (no window, sound muted) at these sizes, in CSS pixels:

| Size | Width x height |
| --- | --- |
| iPhone SE 2nd gen | 375 x 667 |
| iPhone 11 | 414 x 896 |
| Pixel 4a | 393 x 851 |
| Galaxy A51 | 412 x 914 |
| small Android | 360 x 640 |
| desktop | 1280 x 800 |

It measures every button, link button, field, select, tab and switch:

- Text and icons sit inside the control with 8 px on each side, and no text is cut off.
- Each control is 16 px or more from the left and right screen edges. Controls in a fixed or sticky bar are also
  16 px from the top and bottom edges. Headless Chromium has no notch, so the safe area is the screen edge.
- Neighbouring controls are 12 px or more apart, and no two overlap.
- Nothing goes past the screen edge, the page does not scroll sideways, and no control is covered by another element.

A link inside a sentence is text, not a control, and is skipped. A control inside a side scroller (a row that scrolls
sideways on purpose) is not edge checked. A control inside an `inert` subtree (the page behind an open sheet or
dialog) cannot be clicked and is skipped; the sheet's own controls are still measured. A control in a fixed sheet that scrolls, cut off by that sheet, is
not checked against the top and bottom edges (it is reached by scrolling the sheet); a sheet that cannot scroll is
still checked. Mark anything else to skip with `data-layout-ignore` and a reason in the
routes file.

It fails naming the route, the size and the control, and saves a full page picture of each failing screen with the
failing controls outlined in red (`test-results/layout/<route>-<w>x<h>.png`).

It starts only with 8 GB or more free memory: it waits up to 10 minutes, then exits 3 ("NOT RUN"). Exit 2 is a setup
error. Neither is a pass.

### layout.routes.json (each app fills it, at the app root)

```json
{
  "serve": { "command": "npm --prefix web run preview -- --port 4180 --strictPort", "url": "http://127.0.0.1:4180" },
  "playwrightFrom": "web",
  "waitFor": "main",
  "routes": [
    { "name": "home", "path": "/" },
    { "name": "settings", "path": "/settings" },
    { "name": "delete confirm", "path": "/settings", "steps": [{ "click": "#delete-data" }, { "waitFor": "dialog[open]" }] }
  ],
  "ignore": []
}
```

- `serve`: the gate starts this command, waits for `url`, and stops it (and its children) at the end. Build first
  (`npm --prefix web run build`). Or give `baseUrl` instead and start the server yourself.
- `playwrightFrom`: the folder whose `package.json` pins `@playwright/test` (1.65.1). Once per PC:
  `npx playwright install --only-shell chromium` in that folder.
- `routes`: every screen and every state a person can reach (dialogs, menus, sheets, error lines). `steps` takes
  `click`, `fill` (`[selector, text]`), `press`, `waitFor`, `wait` (ms) and `eval`.
- `sizes`, `outDir`, `settleMs`, `minFreeGb` may be set too; the defaults are the table above, `test-results/layout`,
  300 and 8.

Run it:

```bash
npm --prefix web run build
node tools/gates/layout_gate.mjs
```

One route only: `node tools/gates/layout_gate.mjs --only settings`.

### layout_gate and a11y_gate never wait in silence

Both gates read the same keys from the routes file (a11y_gate: `screenTimeoutMs` default 90000).

- A screen gets `screenTimeoutMs` in all (default 60000), then fails with "could not measure (no answer in 60 s, at <step>)".
- While a screen is slow, "layout_gate: still on <screen> (N s, at <step>)" prints every `stallMs` (default 20000).
- When the first `giveUpAfter` screens (default 5) all fail, the gate stops and says the setup is wrong.
- A `serve` server that answers 404 at the base URL for `notFoundMs` (default 15000) is a setup error (exit 2): the
  app is not built. Example: Chalk's `preview:test` serves a build that `build:test` must make first.

## wiring_gate: the model features are real, not a mock

`node tools/gates/wiring_gate.mjs` checks each platform on its own and prints one line per platform:
`wiring_gate [web]: PASS` or `wiring_gate [android]: FAIL (n)`. It fails on:

- **feature-no-caller**: a model feature is registered (a `{ id, mode }` spec on the web, `Feature(id, Mode.X, ...)`
  on Android) but no screen reaches a call that passes its id. The gate follows callers function by function from
  the call up to screen code (a `.tsx` file or a `screens`, `ui` or `components` folder; on Android a `ui` folder or
  a `@Composable` file). A function only a test calls does not count. A screen that only compares or lists the id
  (a ledger filter) does not count.
- **model-name-in-ui**: a model id such as `gemini-2.5-flash` typed in screen code. Read model names from Remote
  Config or the model's own answer.
- **fixed-date**: a fixed date such as `"2026-11-17"` in code that ships. Use the clock.

Check functions that nothing calls (`checkF1` and the like) print as `WARN`; they do not fail the gate.
Test code is skipped: the folders `test`, `tests`, `__tests__`, `e2e`, `fixtures`, `testing`, `dev`, `mocks`,
`androidTest`, `src/test`, and files named `*.test.*`, `*.spec.*`, `*Test.kt` or with fake, demo, mock, stub, seed
or testModel in the name.

Flags: `--platform web` or `--platform android` checks one; `--changed origin/main` checks only the platforms the
change touches (a web only change passes on its own web result while Android is red); `--json` prints one row per
problem with `platform`, `rule`, `file`, `line` and `detail`.

A real exception goes in `kit.gates.json`, with its reason, and the gate prints it as `ALLOWED` each run:
`"wiringAllow": [{ "rule": "fixed-date", "file": "web/src/logic/exportPdf.ts", "text": "2026-01-01", "why": "..." }]`.
An entry with no `why` is a setup error (exit 2).

### wiring_gate on iPhone (`--platform ios`)

Features are found three ways: `FeatureSpec(id: "F8_price")`; a spec helper (a function whose `FeatureSpec` takes its
own parameter) called with a string (`textSpec("F3_note")`, `spec("c1_read")`); or with an enum case
(`spec(.scopeDraft)`), where every case of that enum and every `case "c4_read_whole":` inside the helper counts as a
declared feature. Screen code is a `Screens`, `UI` or `Views` folder or a file with a `View`. Code inside `#if DEBUG`
(the `#else` branch ships) and inside `#Preview` blocks does not ship, so it is neither a caller nor a problem. Test
targets (`*Tests/`) and the vendored `Kit/` are skipped. One more rule on iPhone:

- **release-fake**: a `Fake`, `Demo`, `Mock` or `Stub` type, or `import HybridKitTesting`, outside `#if DEBUG`.

## chrome_side (a real Chrome that never takes his game's focus)

`node tools/gates/chrome_side.mjs --device` starts Chrome headless (no window at all) with a test profile, downloads
Chrome's built-in model once if needed, and asks it one question with the page's network off, while `focus_log.ps1`
records the foreground window every 250 ms and on every change. `--prove --method all` compares the ways to start it.
Results on 17 Nov with a game up: headless 0 focus changes in 60 s and the model answered offline; every windowed way
logged one short foreground change when its window was made. So device proofs run headless. Scripts import
`startSideChrome` and attach Playwright with `connectOverCDP`.

### wiring_gate counts only a call path

A feature reaches a screen only when its id is passed to a router call that runs the model (`run`, `runChecked`,
`text`, `obj`, `objChecked`, `checked`, `stream`), or to an app function that passes that parameter on to one, and a
screen calls that path. An id in a label table (`mapOf`, `listOf`, a `Map`, an object or dictionary key), a `when`
label, a lookup such as `label(id)`, or a call that runs nothing (`willUseCloud`, `describe`, `plan`) does not count.
On iPhone the spec must go into a run call, or into a `let` that a run call in the same function takes.

### wiring_gate: consent before the cloud (rule `cloud-no-consent`)

Every router run call that can go to the cloud must have the person's yes before it, on every call path. Tests:
`tools/gates/test/consent.test.mjs`.

- Which calls: web only calls that pass `consentGiven` (without it the kit router shows the preview itself). Android
  and iPhone every call, because their routers never ask. Phone only calls are skipped: `ONLY_ON_DEVICE`,
  `.onlyOnDevice`, `Side.DEVICE` (not `side ?: Side.DEVICE`), `device: true`, a spec `let` with one of those, or a
  feature registered phone only (`Feature(X, Mode.ONLY_ON_DEVICE)`, web `mode: 'ONLY_ON_DEVICE'`, an iPhone spec table
  line `case .x: defaultMode = .onlyOnDevice`).
- What counts as the yes, earlier in the same function or in every caller up the chain: a consent call (web `ask`,
  `confirm`, `askUp`, `preview`; Android `ask`, `askBeforeCloud`; iPhone `admit`, `needsSheet`, `askBeforeCloud`,
  `confirm`); a function that makes one (only if every function of that name does); a read of the saved yes
  (`consent.textFeatures`, `standingConsent`); a call inside the consent sheet's arguments (`SendSheet`,
  `PreviewSheet`, `ConsentSheet`); an earlier router call in the same function (a retry).
- A button's closure does not cover another button. A call that says `cloud: false` is not a cloud path.
- A queued job's handler (`queue.register("x") { }`, `register(X_JOB)`, web `handlers.x = ...`): every
  `enqueue("x", ...)` must have the yes before it. A job nothing puts in the queue fails.
- App names: `consentCalls` (`{ "web": [...], "android": [...], "ios": [...] }`), `consentSheets` (a list),
  `consentState` (a regex source) in `kit.gates.json`. One known exception: a `wiringAllow` entry with rule
  `cloud-no-consent`, the file and a why.

## release_gate (what ships, per platform)

`node tools/gates/release_gate.mjs [--platform web,android,ios] [--ios-bundle <built .app folder>]`. Token values come
from both debug token files at run time and are never printed, only the file and the offset.

- web: the built folder (`releaseScan`, a string or a list) has no token and no test model; the source has no alias
  of `import.meta.env`; every shared file a `fetch()` names is in the build.
- Android: the release APK or AAB (`releaseApk`, else `android/app/build/outputs/{apk,bundle}/release`) is opened and
  its dex, assets and resources scanned for tokens, Fake or Demo engines and the debug App Check provider; every
  shared file the code names is inside; `default_web_client_id` is kept when the code reads it.
- iPhone: Swift outside `#if DEBUG` has no debug provider and no token. The Mac runs it with `--ios-bundle` on the
  built app: tokens, and every resource opened with `forResource:withExtension:` is in the bundle.

`submit_ready` runs it as the "release scan" check.

## wiring_gate: queued jobs

- `queue-handler-no-router`: a kit queue handler (`queue.register("x") { }`, `queue.register(kind: "x") { }`, web
  `handlers.x = ...`) must reach a router call, itself or through the functions it calls. An empty handler takes the
  job off the queue and no model runs.
- `queue-job-no-handler`: on a platform that registers queue handlers, a job put in the queue with no handler for it
  waits forever.
- `queue-job-not-on-platform`: a job web puts in its queue must be queued on Android and iPhone too. Names match
  across `scope_draft`, `scopeDraft` and `SCOPE_DRAFT`; a constant (`BOOKLET_JOB`) is read back to its string. An app
  that keeps its own list counts through a function named `queue<Job>` (`queueDraft` covers `scope_draft`). A job
  named by a variable is not known to the gate. Allow a real difference with a `wiringAllow` entry that says why.

## device-until-yes (wiring_gate)

A feature the spec runs `ONLY_ON_DEVICE` until the person's yes must not be registered with a mode that can reach
the cloud. `PREFER_ON_DEVICE` falls back to the cloud inside the SDK, with no ask. List those features in
`kit.gates.json`:

    "deviceUntilYes": [{ "feature": "F2_line", "why": "the spec line that asks for it" }]

A registration whose mode is `ONLY_ON_DEVICE`, or switches on the yes (`if (yes) ... else Mode.ONLY_ON_DEVICE`,
`yes ? .preferOnDevice : .onlyOnDevice`), passes. Every entry needs a `why`.

## The saved yes counts only where it guards (cloud-no-consent)

A read of the saved yes (`consent.textFeatures`, `standingConsent`) counts as consent only where it guards the cloud:
an `if`, `guard`, `when`, `require` or `check` condition, a ternary that picks the mode, a name that one of those reads,
or, inside the call, the value of a cloud switch argument (`cloudOnSecondFail = ...`, `consentGiven: ...`). A read used
as any other value (a count, a log line) is not consent.
