# Privacy

Signed First is for renovation contractors. This page says what the app stores, what a model can receive, and how to
delete it.

## What the app stores

On your device:

- Your business, rates, price book, contract clause, jobs and extras.
- Signatures, and a local journal that proves each signature was saved before it was sent anywhere.
- Your settings: the tour and tip counters, your yes for each cloud feature, the "Use the cloud" switch, your age
  answer, and a random number the app uses to share out waiting cloud jobs.
- Cloud requests waiting for your review. They stay on the device until you say yes.
- The ledger of model calls (which side answered, how long it took; no text).
- The event list described below.

In your own account space in Google Firebase (Cloud Firestore), so another device signed in as you shows the same
records:

- Your business and rates, contract clause, price book, jobs and extras.
- A job holds the client's name, site address and contact. A signed extra holds the signer's name and signature.
- On a phone that uses the shared cloud queue, the exact text of a cloud request and counts for each model run (no
  text).

The app signs you in with a guest account the first time it opens. You can link a Google account later.

## What a model can receive

- A model on your device reads your words on the device. Nothing leaves it.
- A cloud model receives only the words shown on the **What goes up** sheet, after you say yes. Names, phone numbers,
  email addresses and street addresses are removed where the app can find them. Check the words before sending.
- Prices, your price book and your client's details are never sent to a model. Code works out every number.
- The cloud is offered only in the United States, Canada, Australia, New Zealand and Jamaica, and only to people 18
  or older.

## Events

The app keeps a list of the last 500 events on your device. It is never sent anywhere. No event holds a name, an
address, an amount, any text you typed, a time of day, or any id. Each value is a whole number or one of the fixed
words listed here.

| Event | Values |
| --- | --- |
| `app_open` | `platform` (one of: web, android, ios); `first_run` (one of: true, false) |
| `setup_start` | none |
| `setup_done` | `ready_workspace` (one of: true, false); `outcome` (one of: success, failed, cancelled) |
| `model_gate_view` | `state` (one of: ready, can_download, downloading, missing, off, failed) |
| `model_download_start` | none |
| `model_download_done` | `outcome` (one of: success, failed, cancelled) |
| `job_create_start` | none |
| `job_create_done` | `outcome` (one of: success, failed, cancelled) |
| `client_line_start` | none |
| `client_line_done` | `kept` (a whole number up to 999); `dropped` (a whole number up to 999); `outcome` (one of: success, failed, cancelled) |
| `extra_start` | none |
| `extra_done` | `outcome` (one of: success, failed, cancelled) |
| `draft_start` | none |
| `draft_done` | `source` (one of: ON_DEVICE, IN_CLOUD, UNKNOWN, APP, HAND, TYPED); `lines` (a whole number up to 999); `dropped` (a whole number up to 999); `tool_calls` (a whole number up to 999); `ms_bucket` (one of: lt2s, 2to10s, 10to30s, gt30s); `outcome` (one of: success, failed, cancelled); `reason` (one of: none, empty, schema, quota, error, timeout, cancelled, stale) |
| `line_edit_start` | none |
| `line_edit_done` | `outcome` (one of: success, failed, cancelled) |
| `details_check_start` | none |
| `details_check_done` | `outcome` (one of: success, failed, cancelled) |
| `note_start` | none |
| `note_done` | `source` (one of: ON_DEVICE, IN_CLOUD, UNKNOWN, APP, HAND, TYPED); `outcome` (one of: success, failed, cancelled) |
| `sign_start` | none |
| `sign_done` | `signal` (one of: online, offline); `outcome` (one of: success, failed, cancelled) |
| `decline_start` | none |
| `decline_done` | `outcome` (one of: success, failed, cancelled) |
| `pdf_start` | none |
| `pdf_done` | `outcome` (one of: success, failed, cancelled) |
| `pdf_share` | none |
| `second_reader_queued` | none |
| `second_reader_start` | none |
| `second_reader_done` | `missed` (a whole number up to 999); `dropped` (a whole number up to 999); `model_index` (a whole number up to 999); `outcome` (one of: success, failed, cancelled); `reason` (one of: none, schema, quota, error, stale, cancelled) |
| `clause_start` | none |
| `clause_done` | `source` (one of: ON_DEVICE, IN_CLOUD, UNKNOWN, APP, HAND, TYPED); `cards` (a whole number up to 999); `dropped` (a whole number up to 999); `outcome` (one of: success, failed, cancelled) |
| `job_summary_start` | none |
| `job_summary_done` | `source` (one of: ON_DEVICE, IN_CLOUD, UNKNOWN, APP, HAND, TYPED); `outcome` (one of: success, failed, cancelled) |
| `replace_start` | none |
| `replace_done` | `outcome` (one of: success, failed, cancelled) |
| `void_start` | none |
| `void_done` | `outcome` (one of: success, failed, cancelled) |
| `price_item_save_start` | none |
| `price_item_save_done` | `kind` (one of: task, material); `outcome` (one of: success, failed, cancelled) |
| `rate_card_save_start` | none |
| `rate_card_save_done` | `outcome` (one of: success, failed, cancelled) |
| `export_start` | none |
| `export_done` | `format` (one of: pdf, csv); `outcome` (one of: success, failed, cancelled) |
| `ledger_view` | none |
| `what_goes_up_view` | none |
| `payload_edit_start` | none |
| `payload_edit_done` | `feature` (one of: draft, second_reader, clause, job_summary); `outcome` (one of: success, failed, cancelled) |
| `cloud_switch` | `on` (one of: true, false) |
| `link_google_start` | none |
| `link_google_done` | `outcome` (one of: success, failed, cancelled) |
| `delete_data_start` | none |

## How to delete it

**Settings**, **Delete my data** removes your records from your account space, then removes the guest account, then
clears this device, including the event list. If the cloud part stops half way, the app says "Deletion paused." and
finishes the next time you have signal.
