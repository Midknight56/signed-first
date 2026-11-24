import Foundation
import HybridKit
import Testing

/// A reinstall keeps Firebase's sign in in the keychain. The new install must not sync to the last install's record
/// (a sync clash before any account is linked), and an app update must not sign anyone out.
@Suite struct FreshInstallTests {
  func freshDefaults() -> UserDefaults {
    let suite = "fresh-install-tests-\(UUID().uuidString)"
    let d = UserDefaults(suiteName: suite)!
    d.removePersistentDomain(forName: suite)
    return d
  }

  func folder(withFile: Bool) throws -> URL {
    let url = FileManager.default.temporaryDirectory.appendingPathComponent("fresh-\(UUID().uuidString)")
    try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
    if withFile { try Data("x".utf8).write(to: url.appendingPathComponent("local")) }
    return url
  }

  @Test func aReinstallWithAnEmptyDataFolderIsFresh() throws {
    #expect(FreshInstall.firstStart(defaults: freshDefaults(), dataFolder: try folder(withFile: false)))
  }

  @Test func aMissingDataFolderIsFresh() {
    let gone = FileManager.default.temporaryDirectory.appendingPathComponent("gone-\(UUID().uuidString)")
    #expect(FreshInstall.firstStart(defaults: freshDefaults(), dataFolder: gone))
  }

  @Test func anUpdateThatKeptItsFilesIsNotFresh() throws {
    #expect(!FreshInstall.firstStart(defaults: freshDefaults(), dataFolder: try folder(withFile: true)))
  }

  @Test func onlyTheFirstStartIsFresh() throws {
    let d = freshDefaults()
    let f = try folder(withFile: false)
    #expect(FreshInstall.firstStart(defaults: d, dataFolder: f))
    #expect(!FreshInstall.firstStart(defaults: d, dataFolder: f))
  }

  @Test func aDebugFreshLaunchCountsAsAReinstall() {
    #expect(FreshInstall.debugFreshLaunch(["app", "-fresh", "-offline"]))
    #expect(FreshInstall.debugFreshLaunch(["app", "-reset", "-seed"]))
    #expect(!FreshInstall.debugFreshLaunch(["app", "-offline"]))
  }

  @Test func onlyAKeptAnonymousUserIsSignedOut() {
    #expect(FreshInstall.shouldSignOut(firstStart: true, hasUser: true, isAnonymous: true))
    #expect(!FreshInstall.shouldSignOut(firstStart: true, hasUser: true, isAnonymous: false))
    #expect(!FreshInstall.shouldSignOut(firstStart: true, hasUser: false, isAnonymous: false))
    #expect(!FreshInstall.shouldSignOut(firstStart: false, hasUser: true, isAnonymous: true))
  }
}
