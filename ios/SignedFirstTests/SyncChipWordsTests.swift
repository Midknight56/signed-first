import Foundation
import Testing
@testable import Signed_First

/// Spec B top bar (lead 18 Nov; Android SyncChipWordsTest): with signal, records the account has not taken yet are "not
/// saved to your account yet"; "waiting for signal" is only for no signal.
@MainActor
struct SyncChipWordsTests {
  @Test func onlineWithRecordsNotTakenSaysNotSavedYet() {
    let app = readyModel()
    app.setOffline(false)
    let n = app.waitingCount
    #expect(n > 0)
    #expect(app.syncWords == "\(n) not saved to your account yet")
  }

  @Test func offlineWithRecordsWaitingSaysWaitingForSignal() {
    let app = readyModel()
    app.setOffline(true)
    let n = app.waitingCount
    #expect(n > 0)
    #expect(app.syncWords == "\(n) waiting for signal")
  }

  /// Spec B top bar: the count is queued cloud jobs plus writes the account has not taken yet (the unsynced list).
  @Test func theCountIsQueuedJobsPlusWritesNotTaken() {
    let app = readyModel()
    app.setOffline(false)
    let jobs = app.queued.filter { $0.state != .removed && $0.state != .done }.count
    #expect(!app.unsynced.isEmpty)
    #expect(app.waitingCount == jobs + app.unsynced.count)
  }

  @Test func nothingWaitingSaysSavedOrNoSignal() {
    let on = makeModel()
    on.setOffline(false)
    #expect(on.waitingCount == 0)
    #expect(on.syncWords == "Saved")
    on.setOffline(true)
    #expect(on.syncWords == "No signal")
  }
}
