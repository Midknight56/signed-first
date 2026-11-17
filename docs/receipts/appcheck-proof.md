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

So App Check is not enforced for Firebase AI Logic on this project yet. The kit lane and the lead were told. The call with a token works.
