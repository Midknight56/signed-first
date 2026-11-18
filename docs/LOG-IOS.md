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
