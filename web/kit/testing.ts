// Test only entry: the test model and the golden runner. A release build must not import this file.
export { createFakeBackend, fakeFromFixture, type FakeBackend, type FakeStep, type FakeDeviceState, type FakeCall } from './fakeModel';
export { runGolden, type GoldenCase, type GoldenFailure } from './testBase';
export { SYNC_PAYLOADS_FORMAT, UID_TOKEN, checkSyncPayloads, decodeValue, encodeValue, replaySyncPayloads, refusals, stableIds, syncPayloadsFile, type SyncPayloads, type SyncWrite, type SyncOp, type FirestoreFns, type ReplayResult } from './syncPayloads';
export { UNFILLED_SLOT, assertNoUnfilledSlots, unfilledSlots } from './slots';
