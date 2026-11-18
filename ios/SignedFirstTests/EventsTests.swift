import Foundation
import HybridKit
import Testing
@testable import Signed_First

/// Analytics events (spec B 4.9; Android EventsTest): every event in shared/tables/events.json is logged on its path,
/// only listed names and parameters go out, every start has exactly one end with an outcome, and Delete my data
/// clears the ring. The iPhone has no model download, so model_download_* are never sent.
@MainActor
struct EventsTests {
  static let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent().appending(path: "SignedFirst")
  static let neverOnIPhone: Set<String> = ["model_download_start", "model_download_done"]

  /// The names the app code sends: `log("x"` and `.logView("x"` send x; `begin("x"` and `.trackSpan("x"` send x_start
  /// and x_done. Not `\b`: Swift's word boundary reads `app.log` as one word.
  static func sent() throws -> Set<String> {
    var out: Set<String> = []
    for f in (FileManager.default.enumerator(atPath: root.path)?.allObjects as? [String] ?? []) where f.hasSuffix(".swift") {
      let text = try String(contentsOf: root.appending(path: f), encoding: .utf8)
      for m in text.matches(of: /(?:^|[^\w])(?:log|logView)\("([a-z0-9_]+)"/) { out.insert(String(m.1)) }
      for m in text.matches(of: /(?:^|[^\w])(?:begin|trackSpan)\("([a-z0-9_]+)"/) { out.formUnion(["\(m.1)_start", "\(m.1)_done"]) }
    }
    return out
  }

  @Test func everyEventInTheTableIsSentSomewhere() throws {
    let app = makeModel()
    let missing = app.events.names.subtracting(try Self.sent()).subtracting(Self.neverOnIPhone).sorted()
    #expect(missing.isEmpty, "\(missing.count) events never sent: \(missing)")
  }

  @Test func everySentNameIsInTheTable() throws {
    let app = makeModel()
    let extra = try Self.sent().filter { !app.events.knows($0) }.sorted()
    #expect(extra.isEmpty, "\(extra)")
  }

  @Test func aNameOrParameterNotInTheTableIsRefused() {
    let app = makeModel()
    app.log("secret_event")
    app.log("cloud_switch", ["on": .word("maybe")])
    app.log("draft_done", ["name": .word("Dana")])
    #expect(app.telemetry.ring.isEmpty)
  }

  @Test func aSpanEndsOnceWithItsOutcome() {
    let app = makeModel()
    let span = app.begin("line_edit")
    span.end("success")
    span.end("cancelled")
    #expect(app.telemetry.ring.map(\.name) == ["line_edit_start", "line_edit_done"])
    #expect(app.telemetry.ring.last?.params == ["outcome": .word("success")])
  }

  @Test func theAppOpenSaysIPhoneAndFirstRun() {
    let app = makeModel()
    app.appOpened()
    #expect(app.telemetry.ring.first?.name == "app_open")
    #expect(app.telemetry.ring.first?.params == ["platform": .word("ios"), "first_run": .word("true")])
  }

  @Test func theCloudSwitchIsLogged() {
    let app = readyModel()
    app.setCloud(false)
    #expect(app.telemetry.ring.last?.name == "cloud_switch")
    #expect(app.telemetry.ring.last?.params == ["on": .word("false")])
  }

  @Test func aDeviceDraftLogsItsPairWithSourceLinesAndTime() async {
    let app = readyModel()
    let o = app.makeDraft(job: app.jobs[0], ask: "add two pot lights in the hall, client supplies fixtures, adds one day")!
    app.ai.draft(orderId: o.id)
    for _ in 0..<100 where !app.telemetry.ring.contains(where: { $0.name == "draft_done" }) { try? await Task.sleep(for: .milliseconds(20)) }
    let done = app.telemetry.ring.first { $0.name == "draft_done" }
    #expect(app.telemetry.ring.contains { $0.name == "draft_start" })
    #expect(done?.params["source"] == .word("ON_DEVICE") && done?.params["outcome"] == .word("success"))
    #expect(done?.params["lines"] != nil && done?.params["ms_bucket"] != nil && done?.params["reason"] == .word("none"))
  }

  @Test func deleteMyDataClearsTheRingAndLogsNothingAfter() async {
    let app = readyModel()
    app.log("ledger_view")
    await app.deleteMyData()
    app.log("ledger_view")
    #expect(app.telemetry.ring.isEmpty)
  }
}
