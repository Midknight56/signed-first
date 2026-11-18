# Tests seen failing first

Each test file was run before its code existed. The failing run is recorded here.

| Date and time (UTC -05:00) | Test files | Failing run | Passing run |
| --- | --- | --- | --- |
| 17 Nov 2026, 4:23 PM | format, numbers, pricing | `Test Files 3 failed (3)`, no tests ran (the modules did not exist) | 68 passed |
| 17 Nov 2026, 4:36 PM | shared | 2 failed: Ajv strict mode refused `required` in an `if`/`then` branch | 5 passed after `strictRequired: false` |
| 17 Nov 2026, 5:05 PM | logic (matcher, scrub, hours, clause, canonical, signing) | `Cannot find module '../../src/domain/matcher'`, no tests ran | 152 of 153; "one point five hours" read as 300 minutes |
| 17 Nov 2026, 5:12 PM | logic | 1 failed: "one point five hours" (case changed to ambiguous, rule added) | 226 passed in all |
| 17 Nov 2026, 5:20 PM | strings and events | planted a banned word and a pass count in a string: 1 failed | 231 passed after it was removed |
| 17 Nov 2026, 5:50 PM | checks (A0 to A5 guard, prompt builders) | `Cannot find module '../../src/domain/checks'`, no tests ran | 284 of 287; D1 found "Tall Thistle" in 3 prompts |
| 17 Nov 2026, 5:52 PM | pricing | new case "trade with no rate and no hours": 1 failed | passed after the trade flag was added |
| 17 Nov 2026, 5:55 PM | scrub | new case S18 "Tall Thistle will add a shelf": 1 failed | 291 passed after the business name rule |
| 17 Nov 2026, about 5:20 PM | end to end flow (12) | before the screens existed: every test stopped at the first screen | 12 passed (6 phone, 6 desktop) |
| 17 Nov 2026, about 5:45 PM | layout gate (69 routes, 6 sizes) | first run: 4643 faults (bar and nav padding, controls behind open sheets, long sheets) | PASS, 414 screens |
| 17 Nov 2026, about 5:50 PM | plural forms | `Cannot find module '../../src/domain/sentences'`, no tests ran | 320 passed |
| 17 Nov 2026, about 5:55 PM | Firestore rules (17) | run against allow everything rules: 16 failed | 17 passed on the spec rules |
| 17 Nov 2026, 6:03 PM | Firestore sync (5) | with the draft revision check removed: 1 failed, 3 writes refused `PERMISSION_DENIED` | 22 passed (rules and sync) |
| 17 Nov 2026, 6:45 PM | theme check (2) | first run: 6 raw viewport heights left in styles.css | 322 passed after they moved to tokens.css |
| 17 Nov 2026, 7:05 PM | real cloud draft | HTTP 400 "The specified schema produces a constraint that has too many states for serving" | HTTP 200, card total +$372.60 "In the cloud" after the model got the light schema |
| 17 Nov 2026, 7:37 PM | whole answer rule (G2, G3, G5b, G16 and 3 order tests) | on the old per row check: 7 failed (rows kept from answers that broke the schema) | 328 passed |
| 17 Nov 2026, 7:44 PM | review cases V01 to V61 that code alone proves (20) | V52: `jobSummaryWorks is not a function`; the old caller sent the oldest 20 works, not the newest 20 | 348 passed |
| 17 Nov 2026, 7:45 PM | review cases on the device store V26 to V31, V59 (5) | V59: `Error: cannot void` after the second replacement was already saved as signed | 353 passed |
| 17 Nov 2026, 7:48 PM | V16 second reader model (1) | `readerModelPlan is not a function`; before, no code kept A3 off the model that answered A1 | 354 passed |
| 17 Nov 2026, 7:49 PM | V54 storage that fails (1) | the order in memory changed although the write threw | 355 passed |
| 17 Nov 2026, 7:56 PM | analytics events from the AI calls (spec 4.9, V62) | the app logged no event at all: `expected [] to deeply equal [ 'draft_start', 'draft_done' ]` | 364 passed |
| Analytics privacy | web/tests/unit/privacy.test.ts | Broke each guard in turn (8:16 PM, 17 Nov): pdf_share row removed from PRIVACY.md; a job_id param added to the table; the count guard switched off; a time put back in the event ring; an event name in main.tsx missing from the table. Each test failed. Restored: 371 pass. |
| 17 Nov 2026, 9:54 PM | A1 supplies statement on a whole ask (G18c and 2 word cases, checks.test.ts) | G18c: the one real line of a cloud answer, whose source quoted the whole ask ("add two pot lights in the hall, client supplies fixtures, adds one day"), was left out as a supplies line; 2 failed | 398 passed |
| 17 Nov 2026, 9:59 PM | the second reader's quota (web/tests/unit/reader-quota.test.ts) | after a 429 on the reader's model only, the draft quota flag turned on: `expected true to be false` | 399 passed |
