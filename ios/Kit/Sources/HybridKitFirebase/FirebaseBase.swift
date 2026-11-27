import FirebaseAppCheck
import FirebaseAuth
import FirebaseCore
import FirebaseFirestore
import FirebaseInstallations
import FirebaseRemoteConfig
import Foundation
import HybridKit

/// Which App Check provider the app uses. The app passes `.debug` from its own `#if DEBUG` block; a package
/// cannot see the app's build setting.
public enum AppCheckMode: Sendable {
  /// Debug builds and the simulator. The debug token is registered in the console, never in the repo.
  case debug
  /// Release builds on a real iPhone.
  case appAttest
}

final class AppAttestFactory: NSObject, AppCheckProviderFactory {
  func createProvider(with app: FirebaseApp) -> (any AppCheckProvider)? { AppAttestProvider(app: app) }
}

/// Starts Firebase the same way in every app: App Check first, then the app, Firestore's offline cache,
/// and Remote Config defaults.
public enum FirebaseBase {
  /// Call once, first thing in the app's `init`. Reads `GoogleService-Info.plist` from the app bundle.
  @MainActor
  public static func start(appCheck: AppCheckMode, remoteDefaults: [String: String]) {
    switch appCheck {
    case .debug:
      // A release build never holds the debug provider; .debug there falls to App Attest.
      #if DEBUG
      AppCheck.setAppCheckProviderFactory(AppCheckDebugProviderFactory())
      #else
      AppCheck.setAppCheckProviderFactory(AppAttestFactory())
      #endif
    case .appAttest: AppCheck.setAppCheckProviderFactory(AppAttestFactory())
    }
    // Read before Firebase writes into the data folder.
    let firstStart = FreshInstall.firstStart() || FreshInstall.debugFreshLaunch()
    FirebaseApp.configure()
    signOutKeptUser(firstStart: firstStart)

    Firestore.firestore().settings = firestoreSettings()

    let config = RemoteConfig.remoteConfig()
    let rcSettings = RemoteConfigSettings()
    rcSettings.minimumFetchInterval = 3600
    config.configSettings = rcSettings
    config.setDefaults(remoteDefaults.mapValues { $0 as NSObject })
  }

  /// A reinstall keeps the last install's anonymous sign in (the keychain survives it). This new setup must not sync
  /// to that install's record, so it gets a new anonymous user at `signInQuietly()`.
  static func signOutKeptUser(firstStart: Bool) {
    let user = Auth.auth().currentUser
    guard FreshInstall.shouldSignOut(firstStart: firstStart, hasUser: user != nil,
                                     isAnonymous: user?.isAnonymous ?? false) else { return }
    try? Auth.auth().signOut()
  }

  static func firestoreSettings() -> FirestoreSettings {
    let settings = FirestoreSettings()
    settings.cacheSettings = PersistentCacheSettings()
    return settings
  }

  /// "Delete my data": stops Firestore, deletes its offline cache on this iPhone (records the person synced and then
  /// turned sync off for stay there otherwise), and starts a fresh instance with the same settings. The kit's
  /// Firestore stores read `Firestore.firestore()` on each use, so they write through the fresh one.
  public static func clearLocalCache() async throws {
    let db = Firestore.firestore()
    try await db.terminate()
    try await db.clearPersistence()
    Firestore.firestore().settings = firestoreSettings()
  }

  /// Deletes this install's Firebase Installations id. Needs the network: `FirebaseLocalCache` tries it after the
  /// local delete, and a failure is kept in `installationsDeletePending` for the app to try again when signal returns.
  public static func deleteInstallation() async throws {
    try await Installations.installations().delete()
    installationsDeletePending = false
  }

  /// True after a delete whose Installations step failed (no signal). Call `deleteInstallation()` again when online,
  /// for example at the next start. Kept in UserDefaults, so it survives the app closing before signal returns.
  public static var installationsDeletePending: Bool {
    get { PendingFlag("installationsDelete").isSet }
    set { PendingFlag("installationsDelete").isSet = newValue }
  }

  public enum SignIn: String, Sendable {
    case signedIn = "signed_in"
    /// No signal on the first run. The app shows "Connect once to finish setup."
    case needsSignal = "needs_signal"
    /// The server refused (for example sign in is not turned on for the project). See `lastSignInError`.
    case failed
  }

  /// The error of the last failed sign in, for the app's log. Never shown to the person.
  nonisolated(unsafe) public private(set) static var lastSignInError: String?

  /// Anonymous sign in. With no signal it answers `needsSignal`; any other refusal is `failed`. Never throws.
  public static func signInQuietly() async -> SignIn {
    if Auth.auth().currentUser != nil { return .signedIn }
    do {
      _ = try await oneSignIn.uid()
      lastSignInError = nil
      return .signedIn
    } catch {
      lastSignInError = String(describing: error)
      let ns = error as NSError
      let network = ns.domain == AuthErrorDomain && ns.code == AuthErrorCode.networkError.rawValue
      return network ? .needsSignal : .failed
    }
  }

  public static var uid: String? { Auth.auth().currentUser?.uid }

  /// Every anonymous sign in goes through here, so two callers at once make one user.
  static let oneSignIn = OneSignIn(currentUid: { Auth.auth().currentUser?.uid },
                                   signIn: { try await Auth.auth().signInAnonymously().user.uid })

  /// Fetch and activate Remote Config. A manual check bypasses the usual 3,600 s cache interval.
  public static func fetchRemoteConfig(force: Bool = false) async -> Bool {
    let config = RemoteConfig.remoteConfig()
    if force {
      guard (try? await config.fetch(withExpirationDuration: 0)) == .success else { return false }
      return (try? await config.activate()) != nil
    }
    guard let status = try? await config.fetchAndActivate() else { return false }
    return status != .error
  }
}

/// Remote Config as the kit's `ConfigSource`. Only values that came from the server count as fetched, so the
/// kit's own defaults and allow list decide the rest.
public struct RemoteConfigSource: ConfigSource {
  public init() {}

  public func string(_ key: String) -> String? {
    let value = RemoteConfig.remoteConfig().configValue(forKey: key)
    return value.source == .remote ? value.stringValue : nil
  }
}

/// Hands `FirebaseBase.clearLocalCache` to `deleteDeviceData(cache:)`, then tries `deleteInstallation()`. With no
/// signal that step fails quietly: the local delete still reports done, and `installationsDeletePending` is set.
public struct FirebaseLocalCache: LocalCache {
  private struct FirestoreCache: LocalCache {
    func clearLocalCache() async throws { try await FirebaseBase.clearLocalCache() }
  }

  public init() {}

  public func clearLocalCache() async throws {
    try await LocalCacheWithLaterStep(
      local: FirestoreCache(),
      later: { try await FirebaseBase.deleteInstallation() },
      onFail: { _ in FirebaseBase.installationsDeletePending = true }
    ).clearLocalCache()
  }
}
