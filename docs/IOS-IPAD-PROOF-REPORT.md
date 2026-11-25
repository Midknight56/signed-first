# Signed First iOS and iPad proof report

`RealModelProofTests` captures the main screen and crops the attachment to the first app window. It converts the window frame from points to pixels using the screen scale. This captures the centered phone-sized window on iPad and uses the original screen capture when the window fills the display on iPhone. The optional `PROOF_SHOTS` PNG exports use the same capture as the named XCTest attachments.

The device draft and cloud clause proof skips before launch on simulators by default because the real on-device model cannot answer there. Set `TEST_RUNNER_PHONE_FAKE=1` in the `xcodebuild` environment to pass `PHONE_FAKE=1` to the test runner and bypass the simulator skip. The scenario still uses live backends and requires `FIRAAppCheckDebugToken`.

## Verification

- XcodeGen generated `ios/SignedFirst.xcodeproj`. The proof source passed Swift 6 type checking against the iOS device and simulator SDKs in Xcode 27.2. The compiler emits a deprecation warning for `UIScreen.main`, which provides the screen scale to the UI test runner.
- The `build-for-testing` attempt used `/Users/adrian/projects/build-ip-signed-first` for DerivedData. Xcode could not write SwiftPM manifest diagnostics to the shared user cache, so compilation stopped during package resolution. See `build.log` in that directory.
- CoreSimulator was unavailable in this session. The simulator paths and on-device crop still need runtime verification.
