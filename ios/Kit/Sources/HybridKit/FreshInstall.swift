import Foundation

/// A reinstall wipes the app's files and UserDefaults but not the keychain, where Firebase keeps its sign in. The new
/// install would then sync this new setup to the last install's cloud record and show a sync clash before any account
/// is linked. The kit signs out a kept anonymous user on the first start of a fresh install.
///
/// Fresh means: this install has no "started" mark in UserDefaults AND the data folder (Application Support) holds
/// nothing. An app update keeps both, so a person who updates keeps their sign in; the mark is set on the first start
/// so later starts never count as fresh.
public enum FreshInstall {
  static let key = "hybridkit-installed"

  /// Call once, before Firebase starts (it writes into the data folder). True on the first start of a fresh install.
  public static func firstStart(defaults: UserDefaults = .standard, dataFolder: URL? = defaultDataFolder,
                                fileManager: FileManager = .default) -> Bool {
    let marked = defaults.bool(forKey: key)
    defaults.set(true, forKey: key)
    if marked { return false }
    guard let dataFolder else { return false }
    let items = (try? fileManager.contentsOfDirectory(atPath: dataFolder.path)) ?? []
    return items.isEmpty
  }

  /// A Debug launch with "-fresh" stands in for a reinstall: the app starts on a new temp data folder, but the
  /// keychain and UserDefaults stay, so `firstStart` cannot see it. Always false in a Release build.
  public static func debugFreshLaunch(_ arguments: [String] = ProcessInfo.processInfo.arguments) -> Bool {
    #if DEBUG
    // This app's test runs start clean with "-reset" (it erases the local store), which is the same reinstall.
    arguments.contains("-fresh") || arguments.contains("-reset")
    #else
    false
    #endif
  }

  /// Sign out only a kept anonymous user. A kept Google account is the person's own and stays.
  public static func shouldSignOut(firstStart: Bool, hasUser: Bool, isAnonymous: Bool) -> Bool {
    firstStart && hasUser && isAnonymous
  }

  public static var defaultDataFolder: URL? {
    FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
  }
}
