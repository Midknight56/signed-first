import Foundation
import Testing

@MainActor
struct ParityCountTests {
  private static let existingReplays: Set<String> = [
    // SignedLogicTests
    "asks.json", "clause.c1.json", "clause.cases.json", "format.cases.json", "gate.cases.json",
    "hash.cases.json", "hours.cases.json", "ledger.cases.json", "matcher.cases.json", "pdf/e1.texts.json",
    "pricing.cases.json", "scrub.cases.json", "workspace.w1.json",
    // SignedFirstTests
    "client-note.cases.json", "guard.cases.json", "model/clause_cards/c1.json", "model/scope_draft/e1.json",
    "sync-payloads/ios.json",
  ]
  // Replayed when the bundle includes the phone sweep fixtures.
  private static let phoneSweepReplays: Set<String> = [
    "client-scope-phone-replies.json", "scope-clause-intro-phone-sweep.json", "messy-reads.json", PhoneReplayBankTests.path,
  ]

  /// What web and Android sync sends, saved by their own tests for the rules replay. The iPhone writes ios.json.
  private static let otherPlatformsWrite: Set<String> = ["sync-payloads/android.json", "sync-payloads/web.json"]

  private static func fixturePaths(in directory: URL, prefix: String = "") throws -> [String] {
    let entries = try FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: [.isDirectoryKey])
    return try entries.flatMap { entry -> [String] in
      let path = prefix + entry.lastPathComponent
      if try entry.resourceValues(forKeys: [.isDirectoryKey]).isDirectory == true {
        return try fixturePaths(in: entry, prefix: path + "/")
      }
      return [path]
    }
  }

  @Test func everyFixtureFileHasAnIPhoneReplay() throws {
    let fixtures = try Self.fixturePaths(in: sharedBundle.appending(path: "fixtures"))
    let covered = Self.existingReplays.union(ModelFixtureReplayTests.replayedPaths)
      .union(Self.otherPlatformsWrite).union(Self.phoneSweepReplays.intersection(fixtures))
    for path in fixtures.sorted() {
      #expect(covered.contains(path), "No iPhone replay for \(path)")
    }
    #expect(covered.subtracting(fixtures).isEmpty, "Replay points to a missing fixture")
  }
}
