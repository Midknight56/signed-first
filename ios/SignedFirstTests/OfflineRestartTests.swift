import Foundation
import HybridKit
import HybridKitTesting
import SignedLogic
import Testing
@testable import Signed_First

/// SF-IOS-GAPS I20, V53 (spec 9.8, line 3311; Android OfflineRestartTest on sf-a-v53): a cold restart with no signal
/// after setup. The ready workspace is saved to the phone's file; a new model reads that file offline, and the jobs,
/// orders and journal are unchanged; the Barlow fonts load from the app's own files, never the network.
@MainActor
struct OfflineRestartTests {
  @Test func aColdRestartWithNoSignalLoadsTheJobsTheJournalAndTheFonts() throws {
    let folder = FileManager.default.temporaryDirectory.appending(path: "sf-v53-\(UUID().uuidString)")
    let suite = "sf-v53-\(UUID().uuidString)"
    // 1. Setup with signal: the ready workspace, written to the phone's file.
    let first = AppModel(folder: folder, defaults: UserDefaults(suiteName: suite)!, backend: FakeBackend([], availability: .available))
    first.setOffline(false)
    #expect(first.loadReadyWorkspace())
    #expect(!first.jobs.isEmpty && !first.journal.isEmpty, "setup saved a job and a journal entry")
    // Compared by id: records saved in the same second may load in either order.
    let (jobs, orders, journal) = (first.jobs.sorted { $0.id < $1.id }, first.orders.sorted { $0.id < $1.id }, first.journal.sorted { $0.id < $1.id })

    // 2. Cold restart with no signal: a new model reads the file.
    let again = AppModel(folder: folder, defaults: UserDefaults(suiteName: suite)!, backend: FakeBackend([], availability: .available))
    again.setOffline(true)
    #expect(again.jobs.sorted { $0.id < $1.id } == jobs, "the jobs load whole")
    #expect(again.orders.sorted { $0.id < $1.id } == orders, "the orders load whole")
    #expect(again.journal.sorted { $0.id < $1.id } == journal, "the journal loads unchanged")
    #expect(again.jobs.contains { $0.name == "Whitfield basement" && $0.status == .open }, "\(again.jobs.map(\.name))")

    // 3. The fonts are in the app; nothing reads one from the network.
    for name in ["Barlow-Regular", "Barlow-SemiBold"] {
      let url = try #require(Bundle.main.url(forResource: name, withExtension: "ttf"), "\(name).ttf ships in the app")
      #expect((try Data(contentsOf: url)).count > 10_000)
    }
    #expect(Glyphs.barlow(12) != nil && Glyphs.barlow(12, semiBold: true) != nil)
  }
}
