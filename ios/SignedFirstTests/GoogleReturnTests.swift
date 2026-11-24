import Foundation
import Testing

/// Google sign in comes back to the app on the config's REVERSED_CLIENT_ID, so the built Info.plist must list it as a
/// URL scheme; without it GoogleSignIn raises "Your app is missing support for the following URL schemes" and the app
/// stops at Link Google. tools/google-url-scheme.sh adds it after Xcode writes the Info.plist.
struct GoogleReturnTests {
  @Test func theBuiltAppListsTheGoogleReturnAddress() throws {
    let config = Bundle.main.url(forResource: "GoogleService-Info", withExtension: "plist")
    // No config, or one with no Google sign in client: Link Google fails quietly and there is nothing to list.
    guard let config, let reversed = NSDictionary(contentsOf: config)?["REVERSED_CLIENT_ID"] as? String else { return }
    let types = Bundle.main.object(forInfoDictionaryKey: "CFBundleURLTypes") as? [[String: Any]] ?? []
    let schemes = types.flatMap { $0["CFBundleURLSchemes"] as? [String] ?? [] }
    #expect(schemes.contains(reversed))
  }

  /// The step must run after Xcode writes the Info.plist. With no input on it, Xcode may run it first: the Release build
  /// did, and the Info.plist written after it dropped the scheme.
  @Test func theReturnAddressStepWaitsForTheInfoPlist() throws {
    let project = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent().appending(path: "project.yml")
    let lines = try String(contentsOf: project, encoding: .utf8).components(separatedBy: "\n")
    let step = try #require(lines.firstIndex { $0.contains("tools/google-url-scheme.sh") })
    let after = lines[(step + 1)..<min(step + 5, lines.count)]
    #expect(after.contains { $0.contains("$(TARGET_BUILD_DIR)/$(INFOPLIST_PATH)") })
  }
}
