import Foundation
import FoundationModels
import HybridKit
import HybridKitTesting
import SignedLogic
import Testing
@testable import Signed_First

@MainActor
struct PhoneReplayBankTests {
  nonisolated static let path = "phone-replay-bank.json"

  nonisolated private static func load() throws -> [[String: Any]] {
    let file = sharedBundle.appending(path: "fixtures/\(path)")
    guard FileManager.default.fileExists(atPath: file.path) else { return [] }
    return try #require(JSONSerialization.jsonObject(with: Data(contentsOf: file)) as? [[String: Any]])
  }

  nonisolated static var caseIDs: [String] {
    ((try? load()) ?? []).compactMap { $0["id"] as? String }
  }

  @Test func bankIsReadableWhenPresent() throws {
    let rows = try Self.load()
    #expect(rows.count == Set(Self.caseIDs).count)
  }

  @Test(arguments: caseIDs)
  func replaysDeviceAnswer(_ id: String) async throws {
    guard let row = try Self.load().first(where: { $0["id"] as? String == id }) else {
      return
    }
    let read = try #require(row["read"] as? String)
    let input = try #require(row["input"] as? String)
    let answers = try #require(row["raw"] as? [String])
    let model = ReplayBackend(answers)
    let folder = FileManager.default.temporaryDirectory.appending(path: "sf-bank-\(UUID().uuidString)")
    let defaults = try #require(UserDefaults(suiteName: folder.lastPathComponent))
    let app = AppModel(folder: folder, defaults: defaults, backend: model)
    app.setOffline(true)
    app.ai.useTools = false
    let actual = try await run(read, input: input, row: row, app: app)
    let shown = try #require(row["shown"] as? [String: Any])
    let expected = try #require(shown["web"])
    if !answers.isEmpty { #expect(!model.fake.requests.isEmpty, "\(id)") }
    #expect(model.fake.requests.allSatisfy { $0.route == .device }, "\(id)")
    let got = try json(actual)
    let want = try json(expected)
    #expect(got == want, "\(id)")
  }

  private func json(_ value: Any) throws -> String {
    let data = try JSONSerialization.data(withJSONObject: value, options: [.sortedKeys, .fragmentsAllowed, .withoutEscapingSlashes])
    return String(decoding: data, as: UTF8.self)
  }

  private func encoded(_ value: some Encodable) throws -> Any {
    try JSONSerialization.jsonObject(with: JSONEncoder().encode(value), options: .fragmentsAllowed)
  }

  private func run(_ read: String, input: String, row: [String: Any], app: AppModel) async throws -> Any {
    switch read {
    case "client_line":
      let result = await app.ai.splitClientLine(String(input.prefix(200)).trimmingCharacters(in: .whitespacesAndNewlines))
      let fields = result?.fields ?? Checks.ClientFields()
      return ["fields": ["name": fields.name, "siteAddress": fields.siteAddress, "phone": fields.phone, "email": fields.email],
              "leftOut": result?.leftOut ?? [], "nothingFilled": result?.nothingFilled ?? true] as [String: Any]
    case "clause_cards":
      await withCheckedContinuation { continuation in
        app.ai.readClause(text: String(input.prefix(6000)), deviceOnly: true) { _ in continuation.resume() }
      }
      return ["result": app.clause?.status.rawValue ?? "failed", "cards": try encoded(app.clause?.cards ?? []),
              "dropped": app.clause?.dropped ?? 0] as [String: Any]
    default: break
    }

    var setup = AppModel.SetupForm()
    setup.businessName = "Mallow Beam Works"
    setup.currency = .CAD
    setup.tradeRatesCents = Dictionary(uniqueKeysWithValues: Trade.allCases.map { ($0.rawValue, 10000) })
    setup.starter = false
    try #require(app.saveSetup(setup))
    let job = try #require(app.makeJob(name: "Practice renovation", client: "", site: "", contact: "", contractCents: nil))
    if read == "scope_draft" {
      let append = row["appendTo"] as? [String: String]
      let order = try seed(app, job: job, ask: append?["ask"] ?? input,
                           works: append?["work"].map { [$0] } ?? [], trade: .drywall)
      app.ai.draft(orderId: order.id, appendQuote: append.map { _ in String(input.prefix(600)) })
      await AITests().wait(app) {
        if case .running = app.draftRuns[order.id]?.phase { return false }
        return true
      }
      let saved = try #require(app.order(order.id))
      let result: String
      switch app.draftRuns[order.id]?.phase {
      case nil: result = "applied"
      case .nothingFound: result = "nothing"
      default: result = "failed"
      }
      return ["result": result, "lines": try encoded(saved.lines), "daysAdded": saved.daysAdded,
              "droppedLines": saved.droppedLines ?? [], "leftOut": try encoded(saved.leftOut ?? [])] as [String: Any]
    }

    let groups = row["orders"] as? [[String: Any]] ?? [["works": [input]]]
    let seeded = try groups.map { group in
      let status = read == "job_summary" ? OrderStatus(rawValue: group["status"] as? String ?? "signed") : .draft
      let order = try seed(app, job: job, works: try #require(group["works"] as? [String]),
                           days: group["days"] as? Int ?? 0)
      return (order.id, try #require(status))
    }
    if read == "job_summary" {
      // The bank describes saved changes without signature evidence. Supply their statuses to the read.
      for (id, status) in seeded {
        let index = try #require(app.orders.firstIndex(where: { $0.id == id }))
        app.orders[index].status = status
      }
      await app.ai.writeJobSummary(job)
      guard let summary = app.job(job.id)?.summary else { return NSNull() }
      return ["text": summary.text, "source": summary.source.rawValue]
    }
    try #require(read == "client_summary")
    let id = try #require(seeded.first?.0)
    let order = try #require(app.order(id))
    app.ai.scheduleIntro(order)
    for _ in 0..<100 {
      let entries = await app.ai.ledger.store.entries()
      if app.lastChip[id + ".intro"] != nil || entries.contains(where: { $0.feature == read && $0.source == .byApp }) { break }
      try await Task.sleep(for: .milliseconds(20))
    }
    let note = try #require(app.order(id)?.note)
    return ["intro": note.intro, "introSource": note.introSource.rawValue, "text": note.text]
  }

  private func seed(_ app: AppModel, job: JobRecord, ask: String = "", works: [String], trade: Trade = .carpentry,
                    days: Int = 0) throws -> OrderRecord {
    let currentJob = try #require(app.job(job.id))
    var order = try #require(app.makeDraft(job: currentJob, ask: ask))
    order.lines = works.enumerated().map { index, work in
      Line(id: "l\(index + 1)", work: String(work.prefix(120)).trimmingCharacters(in: .whitespacesAndNewlines),
           source: "", trade: trade, qtyMilli: 1000, unit: .each, credit: false)
    }
    order.daysAdded = days
    try #require(app.saveOrder(order))
    return order
  }
}

/// Keeps the recorded answer in use on retries and bypasses the demo fixture scripts.
private struct ReplayBackend: ModelBackend {
  let fake: FakeBackend

  init(_ answers: [String]) {
    let steps = answers.map { FakeBackend.Step.answer($0, source: .onDevice) }
    fake = FakeBackend(steps + Array(repeating: steps.last ?? .fail(.badOutput), count: 4))
  }

  var knownAvailability: DeviceAvailability? { .available }
  func deviceAvailability() async -> DeviceAvailability { .available }
  func refreshCredentials() async {}
  func respond(_ request: ModelRequest) async throws -> RawAnswer { try await fake.respond(request) }
  func respond<T: Generable>(_ request: ModelRequest, generating type: T.Type) async throws -> (T, RawAnswer) {
    try await fake.respond(request, generating: type)
  }
}
