import Foundation
import HybridKit
import Testing
@testable import Signed_First

/// Export on the job page (spec B 3.6, 6.9, 4.9; Android ExportTest :165 and :178): ledger-{jobKey}.csv and .pdf, and
/// export_start then export_done with the format and the outcome. A signed or void order keeps its full signedAtDevice.
@MainActor
struct ExportTests {
  @Test(arguments: [false, true]) func theFileIsNamedForTheJobAndBothEventsAreLogged(_ pdf: Bool) throws {
    let app = readyModel()
    let job = app.jobs[0]
    let url = try #require(app.exportLedger(job, pdf: pdf))
    #expect(url.lastPathComponent == "ledger-\(job.jobKey).\(pdf ? "pdf" : "csv")")
    #expect(FileManager.default.fileExists(atPath: url.path))
    let events = app.telemetry.ring.map(\.name)
    #expect(events.suffix(2) == ["export_start", "export_done"])
    #expect(app.telemetry.ring.last?.params == ["format": .word(pdf ? "pdf" : "csv"), "outcome": .word("success")])
  }

  @Test func aSignedOrderKeepsItsFullSignedTime() throws {
    let app = readyModel()
    let job = app.jobs[0]
    let signed = try #require(app.orders(of: job).first { $0.signature != nil })
    let row = try #require(app.exportOrders(job).first { $0.orderKey == signed.orderKey })
    #expect(row.signedAt == signed.signature!.signedAtDevice)
  }
}
