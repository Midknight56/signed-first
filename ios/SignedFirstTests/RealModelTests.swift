import Foundation
import HybridKit
import SignedLogic
import Testing
@testable import Signed_First

/// A build with no backend passed is a real build: it gets the kit's `NoModelBackend` in a unit test host, never the
/// scripted fake, and a feature call ends in the no model state with no rows made up.
@MainActor
struct RealModelTests {
  func bareModel() -> AppModel {
    let folder = FileManager.default.temporaryDirectory.appending(path: "sf-real-\(UUID().uuidString)")
    let defaults = UserDefaults(suiteName: "sf-real-\(UUID().uuidString)")!
    return AppModel(folder: folder, defaults: defaults)
  }

  @Test func noBackendPassedGivesNoModelBackendAndAGateThatIsNotReady() async {
    let app = bareModel()
    #expect(app.backend is NoModelBackend)
    #expect(!app.gate.isReady)
    #expect(app.gateState == .missing(.unknown))
    #expect(await app.backend.deviceAvailability() == .unknown(NoModelBackend.reason))
  }

  @Test func aDraftOnTheBareModelEndsInTheNoModelStateWithZeroRows() async {
    let app = bareModel()
    #expect(app.loadReadyWorkspace())
    let o = app.makeDraft(job: app.jobs[0], ask: "add two pot lights in the hall, client supplies fixtures, adds one day")!
    app.ai.draft(orderId: o.id)
    for _ in 0..<60 where app.draftRuns[o.id]?.phase == .running(onDevice: true) { try? await Task.sleep(for: .milliseconds(50)) }
    let phase = app.draftRuns[o.id]?.phase
    #expect(phase == (app.online ? .cloudOff : .noSignalNoModel))
    #expect(app.cloudOffKey == "cloud.access")
    #expect(app.order(o.id)?.lines.isEmpty == true)
  }

  @Test func theCloudStaysOffUntilARemoteConfigFetchWorked() {
    let app = bareModel()
    #expect(!app.cloudOn)
    #expect(!app.config.isCloudOn)
  }
}
