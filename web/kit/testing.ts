// Test only entry: the test model and the golden runner. A release build must not import this file.
export { createFakeBackend, fakeFromFixture, type FakeBackend, type FakeStep, type FakeDeviceState, type FakeCall } from './fakeModel';
export { runGolden, type GoldenCase, type GoldenFailure } from './testBase';
