# iPhone app log

iPhone lane. Branch `ios-app`. Kit vendored from the shared kit, commit e40a817.

## M1: the logic package (17 Nov 2026)

`ios/SignedLogic` ports `web/src/domain/*.ts` to Swift and runs on the Mac with `swift test`, against the same
`shared/fixtures` as the web.

- Test first. The tests were written from the fixtures and run against a stub of the API that gives wrong answers:
  50 failed checks, then a crash (index out of range on an empty result). Then the real code went in.
- Result: 42 tests in 10 suites pass (numbers, pricing, formats, matcher, scrub and quote test, stated hours, clause
  checks, canonical JSON and hash, sign gate, prompts).
- Port notes. ICU's `\d` matches digits of other scripts, so every pattern uses `[0-9]`. A Swift `String` cannot hold an
  unpaired surrogate, so that hash vector is refused when the text is read back (the canonical writer never writes
  `\ud800`, so the text is not canonical).
- The model answer checks (`Checks.swift`, A0 to A5) are in the package behind a small `AnswerSchema` protocol. Their
  fixture tests run in the app target, with the kit `SchemaGuard` behind the protocol.

## M2: the app, every screen, the tests (17 Nov 2026)

`ios/project.yml` (xcodegen), app `ios/SignedFirst`, tests `ios/SignedFirstTests`. Palette A, no grey: quiet text
is a lighter navy, a disabled primary button is form blue wash.

- Screens (all 23): Tour, Setup, Model gate, Home, Job edit, Job, Ask, Price card (with its sheets: details,
  dropped lines, second reader, contract, price check, cloud preview, no signal, quota), Line edit, Sign, Signed, Signed extra
  (signed, refused, void), Price book, Item edit, Rate card, Contract clause, Settings, Models, Account, What goes up, Ledger,
  Delete my data, About. One picture each (and extra states) in `docs/ios-screens/`, taken by `ios/tools/screens.sh` in the
  lane's own simulator (`-seed`, `-screen <id>`, `-offline`, `-cloud`, `-gate <state>`, `-empty`, `-reset`).
- Logic package: 50 tests (added the signed core and its hash against the web's E1 text and hash, Verify, the ledger CSV,
  the PDF text model, the request envelope). App tests: 36 (model answer checks against the shared fixtures with the kit
  `SchemaGuard`, the store, setup, the ready workspace total $48,626.96, every can sign message, signing with the journal
  first, edit while Sign is open, replace and void, delete my data, restart, CSV and PDF, the six AI calls on the kit test backend,
  the `price_line` tool, the stroke pad).
- Planted faults, each turned a test red, then reverted (all green again after):
  1. labour rounded down instead of half away: 2 logic tests red (the 45 minute at $90.10 case and the W1 order totals);
  2. canonical JSON keys sorted by length first: 5 logic tests red (hash vectors, E1 text and hash);
  3. Sign accepts a draft that was edited while Sign was open: `aDraftEditedWhileSignIsOpenIsRefused` red (2 expectations).
- AI calls: all six go through the kit `HybridRouter` with the kit test backend (`FakeBackend`). Debug builds script it with the shared
  `model/` fixtures (`DemoModel.swift`, `#if DEBUG`). Modes follow the plan (A0 and A2 only on device, A1 prefer device with
  device only until consent, A3 only cloud, A4 and A5 prefer cloud). A1 can take the `price_line` tool path (`useTools`);
  the tool test runs one call on the kit test backend. Release builds have no scripted model: no model answers until the lead wires
  `FirebaseBackend`.

Notes for the lead (not done by me, by rule):
- Firebase is not wired: no `GoogleService-Info.plist`, no sign in, no Remote Config fetch, no App Check. The cloud stays off
  (`KitConfig.isCloudOn` is false until a fetch) and "Link Google" answers with its error line.
- The cloud queue is a local list in `AIService` (What goes up shows it). The kit `CloudQueue` with its Firestore store is
  the lead's step.
- `HybridKitTesting` is linked into the app target so debug screen runs can use the test backend. For a release bundle the
  lead drops that product for the Release configuration (the `release_no_fake_gate` check).
- Kit gap: `SchemaGuard` does not know `if`, `then`, `else` and `not`, so `price-item` and `order` rules of that kind are
  not checked by the guard. The app keeps those rules in code (the sign gate, the void and decline fields).
- Fonts: system condensed type stands in for Barlow until the font files are bundled.
- Home shows "Getting the on device model" with no percent: Apple gives no download percent.
- No `swift test` for the checks in the package: they need the kit guard, so their tests run in the app target.
- The vendored kit files carry internal plan names in some comments (`ios/Kit/Sources/HybridKit`: CloudQueue, HybridRouter,
  ModelGate, Telemetry). The internal names gate fails on them. That is kit code, so I left it for the kit lane.
- Fit: `-width 320` makes a debug run 320 points wide. Card, Line edit, Setup and Sign were looked at in that width: nothing
  leaves its margin. In the top bar at 320 the sync chip shrinks to its icon (its words stay in the accessibility label).
- Extra pictures of states: drafting, cloud preview, no signal with no model, offline price card, void extra, refused extra.

## Theme lane (17 Nov)

- Every colour, font size, corner radius, spacing value, stroke width, fixed size and icon name now lives in
  `ios/SignedFirst/UI/Tokens.swift`, by role: `Tokens.space.*`, `Tokens.radius.*`, `Tokens.line.*`, `Tokens.size.*`,
  `Tokens.font.*`, `Tokens.icon.*`, `Tokens.pdf.*`, `Tokens.ui.*` (UIKit colours). No view holds one. A redesign is a swap of
  that file. Palette A is the only theme. There was no palette B or C, no `-palette` flag and no palette control in this repo
  (checked with a search for "palette"), so nothing was left to remove.
- Theme check (the kit theme check script on `Tokens.swift`): 87 hits at first, the owner then widened it (any width, height or size
  number), and it now prints PASS.
- Planted fault: a `Color(red:)` put back in `AskScreen.swift` made the theme check FAIL with 1 hard coded value outside
  `Tokens.swift`; taken out it prints PASS.
- Tests: logic package 50 passed. App tests 36 passed (after the last edit too).
- Pictures: all 31 retaken in `docs/ios-screens/` and compared with the old ones, ignoring the status bar. 22 are identical.
  The rest differ only in text that changes by itself: the record code (a hash), the drafting seconds counter, the text caret,
  and the Home and Home empty tab bar edge. Two earlier mismatches came from wrong launch flags and were retaken with the
  right ones (`-gate ready` for the model gate, `-cloud -gate off` for the cloud preview, `-cloud` for Models), then matched
  exactly. The new pictures show the Dynamic Island that the old ones did not. The gate sheet title in the "off" picture is
  now navy where the old picture had it black.
- Internal names gate: PASS (261 files).

DONE

## Price card main action and count forms (17 Nov, evening)

- A blind check found the main action of the price card below the fold: the first tap went to Add a line. Get it signed
  (and the reason it cannot be used yet) now sits in a bar pinned above the tab bar. Client said no stays at the end.
- New UI test target `SignedFirstUITests`. `testPriceCardShowsGetItSignedAtLoad` failed before the fix on an iPhone SE
  (3rd generation) simulator (Get it signed at 1058 to 1102, visible area ended at 584) and passes after it, on the SE
  and on the usual simulator. It also checks Client said no ends above the pinned bar.
- The sync chip no longer cuts its words on a narrow top bar: it falls back to its icon and the waiting count. Its
  accessibility label keeps the full words.
- Count forms: the shared words file now has `{n|one|many}` forms. `fillWords` in the logic package fills them first,
  then plain names, as the web does. Tests for 0, 1 and 2, and for every count form in the real file. Home showed
  "1{n|draft|drafts}" before; `testNoUnfilledWordsOnHomeAndCard` failed with the old fill and passes now.
- Tests: logic 53, app 36, UI 2, all green.

## Refuse whole lane: a bad model answer is refused whole (17 Nov)

- `Checks.scopeDraft`, `secondReader` and `clauseCards` now check the whole answer with the schema. A break returns
  `failed: true`, no rows, and `rule` set to "keep to the limits: " plus the first broken field and limit, for example
  "keep to the limits: lines more than 6 items" or "keep to the limits: lines[1].qty must be above 0.0".
- The scope draft step that removes `hours` and `days` before the check stays.
- `AnswerSchema.checkEach` and `KitAnswerSchema.checkEach` are removed (nothing else used them). New method
  `firstIssue(schema, value)` returns the first issue in plain words, or nil.
- `AIService` passes `rule` into `.fail(rule:)` for all three, so the router's retry line names the broken field. The
  tool path of the scope draft also runs the whole check on the recorded lines, so it retries the same way.
- Drops that stay (not schema breaks, so still counted): a quote that is not in the note (scope draft source, second
  reader quote, clause card quote), a repeated line or card kind, a clause card whose days do not match its quote, a
  line whose material cannot be built, and rows past the keep limits after the duplicates are removed.

### Tests

- Red on the old code (new tests, old `Checks.swift` with only the `rule` field added): `scopeDraftWithOneBadRowFailsWhole`,
  `scopeDraftWithTooManyLinesFailsWhole`, `secondReaderWithOneBadRowFailsWhole`, `clauseCardsWithOneBadRowFailsWhole`.
- Green after the change: `swift test` 61 tests; app tests 37; UI tests 2.
- Logic tests are in `ios/SignedLogic/Tests/SignedLogicTests/RefuseWholeTests.swift` (they read the real schema files).
  Grounding tests there prove the quote drops stay.
- App test `aDraftWithOneBadRowIsRefusedWholeThenTheRetryAnswerIsUsed` (`AITests.swift`): first answer has one bad row,
  second is good. The order uses the second answer (total 37260), the second request starts with the retry line naming
  `lines[0].qty`, and the ledger entry of the run carries that rule (the router's retried mark).
- `ChecksTests` now accepts a refused answer for a shared case written for the old drop of rows.
- Theme check PASS. Gates PASS (internal_names 452 files, model 124, public_text 4, secrets 443).

### For the lead

- `web/src/domain/checks.ts` on origin/main (2b58397) still calls `schemaGuard().checkEach` and drops rows in all three
  checks (lines 92, 173, 210). Kit `web/kit/schemaGuard.ts` has the `checkEach` method. Not touched here.
- Shared fixtures that expect dropped rows for a schema break (not edited): `guard.cases.json` guard cases G2 (a line
  missing `work`), G3 (a line with qty 0 or below), G5b (more than 6 lines), and clause case G16 (a card with days below
  1). On iPhone these now give a refused answer, not kept rows and a dropped count. Web and Android still match the old numbers.
- Rule texts are built from the Swift schema checker's words ("must be above 0.0"), so they may read differently on
  other platforms.

DONE

## Greyed main buttons say why (17 Nov)

Rule used: a greyed main button names what is missing right under it. When the person must act, a tap on the greyed
button or on its reason line opens or scrolls to the place and outlines it. When the app is busy, the button shows a
spinner with progress words and has no tap target.

New shared pieces in `ios/SignedFirst/UI/Components.swift`: `GreyReason` (the reason line, a tap target when it points),
`.greyTap` (a tap on the greyed button runs the same action), `NeedMark` and `.needOutline` (the red outline, also read by
a screen reader), and `Field` takes `need:` and `focus:`. New logic `Signing.signNeed` in `SignedLogic` names the first
missing item of Sign (the box, the name, the signature, in screen order).

| Button | Greyed when | Now |
| --- | --- | --- |
| Read my clause (`BookScreens.swift` ClauseScreen) | text empty | "Paste your clause first." under it. A tap on the button or line focuses the box and outlines it. Busy keeps spinner and "Reading ..." words. |
| Draft the extra (`AskScreen.swift`) | under 8 letters | Button and reason now sit in a bar pinned above the keyboard (the keyboard was hiding both). "Say what the client asked for first." or "Add a few more words first." A tap focuses and outlines the box. |
| Link Google (`SettingsScreens.swift` AccountScreen) | no signal, or linking | The label stays "Link Google". "Connect to link." (`account.noSignal`) now sits under it. No place in the app fixes signal, so no tap target. Linking keeps spinner and "Linking". |
| Sign (`SignScreens.swift` SignScreen) | box, name or signature missing | "Tick the box first.", "Type your name first." or "Draw your signature first." A tap scrolls to that place and outlines it (the name also takes the keyboard). Busy shows a spinner with "Signing". |
| Share the PDF (`SignScreens.swift` SignedScreen) | PDF being made | Already spinner and "Making the PDF". The spinner was cream on a pale button and could not be seen, now ink soft. |
| Share the PDF (`SignedExtraScreen.swift`) | PDF being made | Same fix, spinner colour. |
| Void it (`SignedExtraScreen.swift`, void sheet, not in the brief list) | no reason typed | "Say why first." A tap focuses and outlines the Why field. The sheet is now its own `VoidSheet` view so the focus works inside the sheet. |

Spinner colour was also changed on the clause and account busy buttons for the same reason.

### Every other greyed control found (grep of `.disabled` over `ios/SignedFirst`)

| Where | Control | Greyed when | Decision |
| --- | --- | --- | --- |
| `SettingsScreens.swift` DeleteScreen | Delete everything (danger, full width) | offline, or deleting | Already names it above the button ("Connect to delete your cloud copy.", `delete.noSignal`) and shows "Deleting n". Left. |
| `Onboarding.swift` SetupScreen | Save and start | busy | Busy only, shows spinner and "Setting up". Left. |
| `Onboarding.swift` SetupScreen | Use a ready workspace (text button) | offline, or busy | Offline card with `setup.noSignal` is already on the screen. Left. |
| `HomeScreens.swift` job edit | Split (secondary) | paste empty | Not a main action, sits under its own field. Left. |
| `HomeScreens.swift` job screen | Job summary (secondary) | no signed extras, or busy | Not a main action. Left. Its busy state is a spinner with no label (lead may want one). |
| `PriceCardScreen.swift` | Get it signed | person must act | Already done on main (the model). Untouched. |
| `PriceCardScreen.swift` | Write again, days stepper, Edit | no device model, limits, editing | Not main actions. Left. |
| `Components.swift` | Stepper minus and plus | range limits | Standard stepper. Left. |

No toolbar Save and no Next is greyed anywhere (tour Next, job edit Save and rates Save are never disabled; they show an
error line after a tap).

### Tests

- Red on the old code (new UI test file `GreyedButtonTests.swift`, old sources): `testGreyedDraftTheExtraNamesWhatToTypeAndOutlinesTheBox`,
  `testGreyedReadMyClauseNamesWhatToPasteAndOpensTheBox`, `testGreyedSignPointsToTheBoxThenTheNameThenTheSignature`,
  `testGreyedVoidItNamesTheReasonAndOpensTheField`, `testGreyedLinkGoogleNamesTheMissingSignal`,
  `testGreyedSharePdfShowsProgressWords`. All six failed. The PDF one fails on old code only because the debug flag
  `-pdfbusy` (new, debug builds only, holds the button busy) does not exist there.
- The logic test `greyedSignNamesWhatIsMissing` could not run on the old code: `Signing.signNeed` does not exist, so it
  fails to build.
- Green after: `swift test` 62 tests; app tests 38; UI tests 9 (6 new, 3 old). Run on simulator AAFDC1E9.
- `MainActionTests` now launch with `-reset`. The sign screen run approves the details of the first draft and that
  leaked into the Price card test (it failed once, after the new sign test ran first).
- Theme check PASS. Gates PASS (internal_names 465 files, model 123, public_text 4, secrets 454).

### Pictures (smallest phone, SignedSE26 BEC54E25)

In `docs/ios-screens/`. Looked at each one: nothing clipped, nothing behind the tab bar or the keyboard.

| File | Shows |
| --- | --- |
| `G01-ask-greyed.png`, `G01-ask-tapped.png` | Draft the extra greyed with its reason above the keyboard, then after a tap with the box outlined |
| `G02-clause-greyed.png`, `G02-clause-tapped.png` | Read my clause greyed, then the box outlined with the keyboard up |
| `G03-account-offline-greyed.png` | Link Google greyed with "Connect to link." under it |
| `G04-sign-greyed.png`, `G04-sign-tapped.png` | Sign greyed with "Tick the box first.", then the box outlined |
| `G05-void-greyed.png`, `G05-void-tapped.png` | Void it greyed with "Say why first.", then Why outlined with the keyboard up |
| `G06-pdf-busy-signed.png`, `G06-pdf-busy-extra.png` | Share the PDF while the PDF is made |

### For the lead: lines with no key

| File | Line | Words |
| --- | --- | --- |
| `ios/SignedFirst/Screens/AskScreen.swift` | 23 | Say what the client asked for first. |
| `ios/SignedFirst/Screens/AskScreen.swift` | 24 | Add a few more words first. |
| `ios/SignedFirst/Screens/BookScreens.swift` | 248 | Paste your clause first. |
| `ios/SignedFirst/Screens/SignScreens.swift` | 125 | Tick the box first. |
| `ios/SignedFirst/Screens/SignScreens.swift` | 126 | Type your name first. |
| `ios/SignedFirst/Screens/SignScreens.swift` | 127 | Draw your signature first. |
| `ios/SignedFirst/Screens/SignScreens.swift` | 191 | Signing |
| `ios/SignedFirst/Screens/SignedExtraScreen.swift` | 169 | Say why first. |

The web has the same greyed buttons, so these keys would serve it too. `shared/` was not touched.

## R1: the real model, no scripted model in a release build (17 Nov 2026)

Lane `ios-sf-real`. Branch `ios-app`. Kit is 09adcc9, not touched. `shared/`, `web/`, `android/` not touched.

### What changed

- `Data/AppModel.swift`: with no backend passed, the model asks `HybridStart.backend(...)`. In a debug build run with
  `-fakeModel` it gets the scripted `FakeBackend`. Anything else gets Firebase, or `NoModelBackend` when the bundle has no
  config file or the process is a unit test host. The app check mode is `.debug` in DEBUG and `.appAttest` in release.
- `import HybridKitTesting`, `FakeBackend`, `Demo` and every demo launch flag are only inside `#if DEBUG`. The `fake` property is now a
  debug only property that reads the backend.
- Config source: `RemoteConfigSource()` when the backend is the real one, else the local values a test sets.
  After start, `HybridStart.connect()` runs; when it works the model calls `markFetched()`, stores the fetch time, and
  restarts any second reader that waited for the cloud.
- `project.yml`: post build script `sh "$SRCROOT/Kit/tools/copy-firebase-config.sh" signed-first`. It copies the private
  config into the built app only. `GoogleService-Info.plist` is in `.gitignore` and no copy is tracked (`git ls-files`: 0).
- `AIService.useTools` starts on for the real backend (the device draft calls `price_line`), off only for the scripted
  model. With it off, Apple's model did not return JSON with a lines list (`badOutput`: "Answer with only JSON that has a
  lines list"), so no draft came back. With it on, the real device draft works.
- Model names: no model name is typed in Swift or in the strings file. Names come from `shared/rules/model-defaults.json`
  and Remote Config. Nothing to change here.
- UI tests pass `-fakeModel`.

### Tests, shown red first

New file `SignedFirstTests/RealModelTests.swift`, run on the old code (simulator AAFDC1E9):

| Test | Old code |
| --- | --- |
| `noBackendPassedGivesNoModelBackendAndAGateThatIsNotReady` | FAILED (4 issues: backend is the scripted model, gate ready) |
| `aDraftOnTheBareModelEndsInTheNoModelStateWithZeroRows` | FAILED (2 issues: scripted rows appeared) |
| `theCloudStaysOffUntilARemoteConfigFetchWorked` | passed (it guards the new code) |

Release build on the old code: it built (`BUILD SUCCEEDED`), but `FakeBackend` stood outside `#if DEBUG` at
`Data/AppModel.swift:44` and `:81`.

Release build now (`xcodebuild build ... -configuration Release -destination 'generic/platform=iOS Simulator'`): last line
`** BUILD SUCCEEDED **`. The build log says `copy-firebase-config: copied the signed-first config`, and the built app holds
`GoogleService-Info.plist`.

Green after: `swift test` 62 tests; app tests 41 (38 old, 3 new); UI tests 9 pass and 1 skipped (the proof test skips with
no token in its environment).

Left over, for the lead: the Release binary still links the kit testing library as unreachable code (the names
`FakeBackend` and `FakeClock` are in its symbols). No app code reaches it. Xcode cannot link a package product in debug only
from `project.yml`; a kit side split would remove it.

### Real proof (free tier, one device call, one cloud call)

Test `SignedFirstUITests/RealModelProofTests`, launched with no `-fakeModel`, locale en_CA. The App Check debug token went in
by environment only and is in no log, picture or commit.

| Call | Result |
| --- | --- |
| Device: a draft of "add two pot lights in the hall, client supplies fixtures, adds one day" | Lines came back, chip reads On this device. Picture R01. |
| Cloud: Read my clause, the preview sheet, Send these words | Cards came back. Ledger run reads `In the cloud, gemini-3.5-flash-lite`, 2,195 ms, Yes. Pictures R02, R03, R05. |

The ledger (R04) shows Draft on this device 1 and Contract clause in the cloud 1.

Finding for the lead, the second reader: after the draft the app runs the second reader on `gemini-3.8-flash`. That call
never answers. The kit ends it at its 45 second limit with `FailureKind.timeout` and the ledger counts one failed try. A
direct probe of the same backend on the same account: `gemini-3.5-flash-lite` answered in 1.7 seconds, `gemini-3.8-flash`
had no answer after 100 seconds. There was no HTTP code or App Check error: App Check gave a token and sign in worked. The
name comes from `second_reader_model` in `shared/rules/model-defaults.json` (and the Remote Config template), which this lane
does not change. Because of this, the cloud proof uses Read my clause, which runs on the primary model.

Count of real calls made: the two proof calls, the second reader runs that the app starts by itself after each draft (one
per proof run, all timeouts), and two direct probes (one to each model) while finding the cause.

### Pictures

In `docs/ios-screens/`. Looked at each one: no token, nothing clipped.

| File | Shows |
| --- | --- |
| `R01-real-device-draft.png` | The real device draft with the On this device chip |
| `R02-real-cloud-clause-cards.png` | The clause cards the cloud gave |
| `R03-real-cloud-preview-sheet.png` | The exact words shown before they go to the cloud |
| `R04-real-ledger.png` | The ledger after the two calls |
| `R05-real-ledger-cloud-run.png` | The ledger run: In the cloud, gemini-3.5-flash-lite |

### Checks

Theme check PASS. Gates PASS (internal_names 613 files, model 123, public_text 5, secrets 601 with 3 known debug tokens).

## ios-sf-real: the left out rules from main (17 Nov)

Ported the two web commits fa421f5 (time only lines, the note while the price is not ready) and 55c25fa (one left out
list: repeat lines and client supplies lines) to the iPhone. Nothing in `ios/Kit`, `shared/`, `web/` or `android/` changed.

### What changed

| Place | Change |
| --- | --- |
| `SignedLogic/Rules.swift` | Reads `shared/rules/time-only.json` and `shared/rules/supplies-only.json`. No word list is typed in Swift. |
| `SignedLogic/Checks.swift` | `isTimeOnly`, `isSuppliesStatement`, the repeat check, and `ScopeResult.leftOut` (`work`, `why` of time, repeat or supplies, `line`). Same order of steps as the web: quote check, time only, then repeat and supplies after the lines are built. |
| `SignedLogic/Signing.swift` | `moneySentence` and `buildNote` take `complete`. While a line needs something the note says the price is not ready. |
| `Data/Models.swift`, `Data/AIService.swift` | The order keeps `leftOut` (the shape of `order.schema.json`), set on every draft. `droppedLines` stays for rows not in the words. |
| `Data/AppModel+Orders.swift`, `Screens/PriceCardScreen.swift` | The note and the card use `complete`. One chip for the time lines, one for the supplies lines, one for each repeat line. Each chip opens a sheet with the lines in their own words. |
| `Data/DemoModel.swift` | Debug only: the launch flag `-draftCase <id>` makes the scripted model give a stored guard case. |

Chip and sheet words come from the shared keys `card.droppedTime`, `card.droppedSupplies` and `card.droppedRepeat` (with
`{line}`) through the shared plural forms. `card.dropped` and `card.droppedMany` stay for the rows not in the words. No
word is typed in Swift.

### Tests

The two red tests now pass with no change to any fixture: `SigningTests.theNoteIsBuiltByCode` (the test now passes the
fixture's `complete` value to `buildNote`) and app `ChecksTests.guardCases` (kept works and dropped count; it now also
compares `leftOut` with the fixture).

| Run | Result |
| --- | --- |
| `swift test` in `ios/SignedLogic` | 65 tests in 15 suites passed (new: `LeftOutTests`) |
| App tests `SignedFirstTests` | TEST SUCCEEDED |
| UI tests, whole suite on the iPhone 17 simulator AAFDC1E9 | 12 run, 1 skipped (the real model proof, which needs the App Check token), 0 failed (new: `LeftOutListTests`, G18 and G18b) |
| Release build | BUILD SUCCEEDED |

### Checks

Theme check PASS. internal_names PASS (641 files), model PASS (131 files), public_text PASS (5 files), secrets PASS (626
files, 3 known debug tokens). `node tools/gates/wiring_gate.mjs --platform ios` PASS (6 features reach a screen).

### Pictures

On the smallest phone (BEC54E25-60E8-4BB0-9D9B-92CDF3D12960). Looked at each one: nothing clipped.

| File | Shows |
| --- | --- |
| `docs/ios-screens/L01-left-out-list-small-phone.png` | G18: the time chip and the supplies chip under the lines, with the shared words |
| `docs/ios-screens/L02-left-out-time-sheet.png` | The time sheet with the line "adds one day" |

The repeat chip (G18b, "It repeats line 1.") is checked by `testRepeatLineNamesTheLineItRepeats`.

DONE
