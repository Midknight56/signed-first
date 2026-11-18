import Foundation
import HybridKit

/// How an app picks its real backend. The Firebase config file is copied into the app bundle at build time
/// (`Kit/tools/copy-firebase-config.sh`) and never committed. With it, Firebase starts and the real model answers;
/// without it, the app gets `NoModelBackend` and shows the no model state.
public enum HybridStart {
  public static func hasConfig(_ bundle: Bundle = .main) -> Bool {
    bundle.url(forResource: "GoogleService-Info", withExtension: "plist") != nil
  }

  /// A unit test run hosted in the app starts nothing: its tests pass their own scripted backend.
  public static var underTests: Bool { ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] != nil }

  /// Starts Firebase once and returns the real backend, or `NoModelBackend` when the bundle has no config file.
  @MainActor
  public static func backend(appCheck: AppCheckMode, remoteDefaults: [String: String], bundle: Bundle = .main) -> any ModelBackend {
    guard hasConfig(bundle), !underTests else { return NoModelBackend() }
    if !started {
      FirebaseBase.start(appCheck: appCheck, remoteDefaults: remoteDefaults)
      started = true
    }
    return FirebaseBackend()
  }

  /// Signs in and fetches Remote Config. True when the fetch worked: the app then calls `KitConfig.markFetched()`.
  @MainActor
  public static func connect() async -> Bool {
    guard started else { return false }
    _ = await FirebaseBase.signInQuietly()
    return await FirebaseBase.fetchRemoteConfig()
  }

  @MainActor private static var started = false
}
