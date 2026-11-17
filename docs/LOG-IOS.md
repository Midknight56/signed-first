# iPhone app log

Lane ios-signed-first. Branch `ios-app`. Kit vendored from hybrid-kit commit e40a817.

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
