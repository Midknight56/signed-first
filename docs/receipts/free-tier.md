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
The second reader stays `gemini-3.8-flash`, a different model from the one that drafts.

## Live Remote Config

Read back 17 Nov 2026, 4:38 PM (UTC -05:00), with `firebase remoteconfig:get`: version 2,
`cloud_model_primary` `gemini-3.5-flash-lite`, `cloud_model_list` `["gemini-3.5-flash-lite","gemini-4-hydrogen","gemini-3.8-flash"]`,
`second_reader_model` `gemini-3.8-flash`, `cloud_enabled` default `false`. Before it was published, one call to
`gemini-3.5-flash-lite` through Firebase AI Logic with an App Check token answered HTTP 200 with modelVersion
`gemini-3.5-flash-lite` (`docs/receipts/appcheck-proof.md`).
