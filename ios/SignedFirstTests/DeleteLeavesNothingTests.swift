import Foundation
import HybridKitTesting
import Testing
@testable import Signed_First

/// Delete my data (spec B, Android DeleteDataTest): after it, nothing the app wrote is left on the device. Not the
/// workspace file, not a damaged copy of it, not a PDF or CSV made for sharing, not one settings key.
@MainActor
struct DeleteLeavesNothingTests {
  func files(in folder: URL) -> [String] {
    let all = FileManager.default.enumerator(at: folder, includingPropertiesForKeys: [.isRegularFileKey])?.allObjects as? [URL] ?? []
    return all.filter { (try? $0.resourceValues(forKeys: [.isRegularFileKey]).isRegularFile) == true }.map(\.lastPathComponent)
  }

  @Test func deleteMyDataLeavesNoFileAndNoKey() throws {
    let folder = FileManager.default.temporaryDirectory.appending(path: "sf-delete-\(UUID().uuidString)")
    let suite = "sf-delete-\(UUID().uuidString)"
    let defaults = UserDefaults(suiteName: suite)!
    let app = AppModel(folder: folder, defaults: defaults, backend: FakeBackend([]))
    #expect(app.loadReadyWorkspace())
    app.config.setUserCloudSwitch(true)
    let signed = try #require(app.orders.first { $0.signature != nil })
    let made = [app.orderPdf(signed), app.exportLedger(app.jobs[0], pdf: true), app.exportLedger(app.jobs[0], pdf: false), app.exportRecords()].compactMap { $0 }
    #expect(made.count == 4, "every share file is made")
    try Data("damaged".utf8).write(to: folder.appending(path: "workspace.json.damaged"))
    #expect(!files(in: folder).isEmpty)

    app.eraseLocal()

    #expect(files(in: folder).isEmpty, "files left: \(files(in: folder))")
    for url in made { #expect(!FileManager.default.fileExists(atPath: url.path), "left: \(url.lastPathComponent)") }
    #expect((defaults.persistentDomain(forName: suite) ?? [:]).isEmpty, "keys left: \(defaults.persistentDomain(forName: suite)?.keys.sorted() ?? [])")
  }
}
