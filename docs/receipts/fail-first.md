# Tests seen failing first

Each test file was run before its code existed. The failing run is recorded here.

| Date and time (UTC -05:00) | Test files | Failing run | Passing run |
| --- | --- | --- | --- |
| 17 Nov 2026, 4:23 PM | format, numbers, pricing | `Test Files 3 failed (3)`, no tests ran (the modules did not exist) | 68 passed |
| 17 Nov 2026, 4:36 PM | shared | 2 failed: Ajv strict mode refused `required` in an `if`/`then` branch | 5 passed after `strictRequired: false` |
