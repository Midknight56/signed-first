# Proof tests ready for the iPad visit: brief (25 Nov 2026)

You own the app worktrees named in your task, each `/Users/adrian/projects/ip-<app>`, branch `ios-ipad-proof`. Work
only there. Do not push. Name no AI tool in commits. No attribution lines. If git cannot lock, leave it uncommitted.

On Sat 28 Nov we run each app's real model proof tests on an iPad Pro 12.9 (6th gen, M2). The apps are iPhone only, so
iPadOS shows each in a phone-shaped window in the middle of the screen. Proof tests: `ios/<App>UITests/PhoneProofTests.swift`
(CMH, WWG, DD, RW, ER) and `ios/<App>UITests/RealModelProofTests.swift` (SF, HW, Chalk).

1. Pictures: on iPad, `XCUIApplication.screenshot()` returned a half width image that cut off the window (1024x2732 on
   a 2048x2732 screen). Add a small helper in the proof test file: take `XCUIScreen.main.screenshot()`, crop it to
   `app.windows.firstMatch.frame` times the screen scale, and use it for every proof attachment. On iPhone it must give
   the same picture as before (the window is the whole screen).
2. A proof test with no scripted answers cannot pass on a simulator (Apple's model says Ready there, but every answer
   fails). Skip it on a simulator unless `PHONE_FAKE=1` (`#if targetEnvironment(simulator)` plus `XCTSkip`), so a
   full simulator run is green. The real device run is unchanged.
3. CMH only: the proof line "9 to 5:30, half hour lunch" is read by the app's own rules first (no model call, "Read by
   rules", no chip), on a phone too. Pick a shift line the rules cannot read but the model can (read
   `ios/CountMyHoursLogic` ShiftRules and `shared/fixtures/logic/shift_rules.json`, and prove it with a unit test that
   ShiftRules returns no read for it). With `PHONE_FAKE=1`, script the fake model's answer for that line so the chip
   shows (see `ios/CountMyHours/Domain/Data/HoursDemo.swift` and `FakeBackend`).
4. Build each app into `/Users/adrian/projects/build-ip-<app>`. The lane runs the simulators.
5. Write `docs/IOS-IPAD-PROOF-REPORT.md` in each worktree: what changed and why.
