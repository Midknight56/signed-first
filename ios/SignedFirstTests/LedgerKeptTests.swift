import Foundation
import HybridKit
import HybridKitTesting
import SignedLogic
import Testing
@testable import Signed_First

/// Found on the phone, 19 Nov 2026: the iPhone kept the ledger in memory, so after a restart Settings, Ledger said
/// "No model calls yet" even after a clause read. Web keeps it in its key value store and Android in local/ledger.json.
/// The clause screen also showed no side chip; web (more.tsx) and Android (ScreensBook.kt) show one next to the heading.
@MainActor
struct LedgerKeptTests {
  @Test func theLedgerSurvivesARestart() async {
    let folder = FileManager.default.temporaryDirectory.appending(path: "sf-ledger-\(UUID().uuidString)")
    let defaults = UserDefaults(suiteName: "sf-ledger-\(UUID().uuidString)")!
    let first = AppModel(folder: folder, defaults: defaults, backend: FakeBackend([], availability: .available))
    await first.ledgerStore.append(LedgerEntry(feature: "clause_cards", source: .inCloud, ok: true, at: Date()))
    let next = AppModel(folder: folder, defaults: defaults, backend: FakeBackend([], availability: .available))
    #expect(await next.ledgerStore.entries().map(\.feature) == ["clause_cards"])
  }

  @Test func deleteMyDataEmptiesTheKeptLedger() async throws {
    let app = makeModel()
    await app.ledgerStore.append(LedgerEntry(feature: "clause_cards", source: .inCloud, ok: true, at: Date()))
    try await deleteDeviceData(stores: [], ledger: app.ledgerStore)
    #expect(await app.ledgerStore.entries().isEmpty)
  }

  @Test func theClauseChipNamesTheSide() {
    #expect(SourceChip.clause(.IN_CLOUD).map { SourceChip.label($0.source, unknown: $0.unknown) } == T("chip.inCloud"))
    #expect(SourceChip.clause(.ON_DEVICE).map { SourceChip.label($0.source, unknown: $0.unknown) } == T("chip.onDevice"))
    #expect(SourceChip.clause(.UNKNOWN).map { SourceChip.label($0.source, unknown: $0.unknown) } == "Source not reported")
    #expect(SourceChip.clause(nil) == nil)
  }
}
