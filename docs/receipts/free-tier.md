# Free cloud model limits for this project

Read 17 Nov 2026, about 4:40 PM (UTC -05:00), from the Service Usage API for project `signed-first-mk`
(`generate_content_free_tier_requests`, each bucket's `effectiveLimit`). The project is on the Spark plan with no
billing account.

| Model | Requests a day | Requests a minute |
| --- | --- | --- |
| `gemini-3.5-flash-lite` | 500 | 15 |
| `gemini-4-hydrogen` | 20 | 5 |
| `gemini-3.8-flash` | 20 | 5 |

Daily limits reset at midnight Pacific time (https://aistudio.google.com/docs/rate-limits).

Because of these numbers the model with the largest daily limit goes first: `cloud_model_primary` is
`gemini-3.5-flash-lite` and `cloud_model_list` is `gemini-3.5-flash-lite`, `gemini-4-hydrogen`, `gemini-3.8-flash`.
The second reader is `gemini-4-hydrogen`, a different model from the one that drafts (see the section below).

## Live Remote Config

Read back 17 Nov 2026, 4:38 PM (UTC -05:00), with `firebase remoteconfig:get`: version 2,
`cloud_model_primary` `gemini-3.5-flash-lite`, `cloud_model_list` `["gemini-3.5-flash-lite","gemini-4-hydrogen","gemini-3.8-flash"]`,
`second_reader_model` `gemini-3.8-flash`, `cloud_enabled` default `false`. Before it was published, one call to
`gemini-3.5-flash-lite` through Firebase AI Logic with an App Check token answered HTTP 200 with modelVersion
`gemini-3.5-flash-lite` (`docs/receipts/appcheck-proof.md`).

## Second reader model (17 Nov 2026, 10:00 PM)

Timed on the web release build against `signed-first-mk`, from `web/tests/real/reader-probe.mjs`. Every raw answer is kept
in a local receipt that is not committed.

| Time | Model | Answer | Time to answer |
| --- | --- | --- | --- |
| 9:56 PM | `gemini-3.8-flash` | HTTP 429 `RESOURCE_EXHAUSTED`, "Generate content requests per day limit exceeded on Free Tier", `quotaValue` "20", "Please retry in 5h6m6.607720957s." | 340 ms |
| 9:57 PM | `gemini-4-hydrogen` | HTTP 200, `{"missed": []}`, `thoughtsTokenCount` 154, `modelVersion` `gemini-4-hydrogen` | 14,572 ms |
| 9:57 PM | `gemini-3.5-flash-lite` (the draft, for comparison) | HTTP 200, one line, no thought tokens | 981 ms |

So `second_reader_model` is now `gemini-4-hydrogen` (shared/rules/model-defaults.json and remoteconfig.template.json).
It is one value and not a list, because the iPhone app reads it as one string. It is still never the model that drafted
(V16): a draft that stepped down to `gemini-4-hydrogen` leaves the reader unavailable.

`gemini-3.8-flash` could not be timed tonight: its 20 requests for the day were used up, and they come back at midnight
Pacific time (3:00 AM Jamaica time). `gemini-4-hydrogen` thinks before it answers. The SDK has `thinkingConfig`
(`thinkingLevel` MINIMAL to HIGH, or `thinkingBudget`), but the call settings are built in the kit, so a lower level is
a kit change. At 14.6 s it is inside the reader's 45 s limit.

A 429 on the reader's model now leaves the drafts alone: before, it turned on the draft quota flag and every cloud
draft said the free limit was used up while the draft model still had requests left
(`web/tests/unit/reader-quota.test.ts`).
