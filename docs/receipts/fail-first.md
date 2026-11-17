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
