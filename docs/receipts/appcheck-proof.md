# App Check proof

Output of the kit tool `appcheck_proof.mjs`, run 17 Nov 2026 4:37 PM (UTC -05:00):

```
appcheck_proof 2026-11-17T21:37:55.064Z model gemini-3.5-flash-lite
signed-first-mk: no App Check token -> HTTP 200 ""
signed-first-mk: exchangeDebugToken -> HTTP 200 ttl 3600s
signed-first-mk: with App Check token -> HTTP 200 "ready" modelVersion gemini-3.5-flash-lite
result: FAIL
```

A second call with no App Check token, the same minute, answered:

```
HTTP 200, text "ready", modelVersion gemini-3.5-flash-lite
```

At the time of this check, Firebase AI Logic accepted calls without App Check. The team that maintains the kit and the project lead were told. The call with a token worked.

## Enforcement proof, 17 Nov 2026, 4:47 PM

Enforcement for the AI Logic service was set at 4:31 PM (read back as `ENFORCED`, updateTime
`2026-11-17T21:31:15Z`). The earlier no token answer came 6 minutes in, inside the stated spread of up to 15 minutes.

| Call | Result |
| --- | --- |
| No App Check token | HTTP 401 `Firebase App Check token is invalid.` |
| With an App Check token | HTTP 200 `Ready` |

The per user limit on this project is 10 requests a minute.
