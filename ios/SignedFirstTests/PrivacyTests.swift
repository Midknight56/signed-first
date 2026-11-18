import Foundation
import Testing
@testable import Signed_First

/// The Privacy row opens the policy page the web build makes from PRIVACY.md (as Android and web), and PRIVACY.md names
/// every event the app may send.
struct PrivacyTests {
  static let repo = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()

  @Test func thePolicyAddressIsTheHostedPage() {
    #expect(Privacy.url == URL(string: "https://signed-first-mk.web.app/privacy"))
  }

  @Test func theScreenHasThePrivacyRowOpeningThatAddress() throws {
    let screen = try String(contentsOf: Self.repo.appending(path: "ios/SignedFirst/Screens/SettingsScreens.swift"), encoding: .utf8)
    #expect(screen.contains(#"T("settings.privacy")"#))
    #expect(screen.contains("Privacy.url"))
  }

  @Test func privacyMdNamesEveryEventInTheTable() throws {
    let policy = try String(contentsOf: Self.repo.appending(path: "PRIVACY.md"), encoding: .utf8)
    let table = try JSONSerialization.jsonObject(with: Data(contentsOf: Self.repo.appending(path: "shared/tables/events.json"))) as! [String: Any]
    let missing = table.keys.filter { !$0.hasPrefix("$") && !policy.contains($0) }.sorted()
    #expect(missing.isEmpty, "\(missing)")
  }
}
