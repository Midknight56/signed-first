import Foundation
import HybridKitTesting
import Testing
@testable import Signed_First

@MainActor
struct CredentialWaitWordsTests {
  @Test func unsignedDraftShowsSignInWaitUntilFailure() async throws {
    let (app, id) = try await cloudDraft(uid: nil, retry: .fail(.appCheck), words: "Still waiting for sign in.")
    #expect(app.draftRuns[id]?.phase == .noAccess)
  }

  @Test func signedInDraftShowsCloudWaitUntilAnswer() async throws {
    let answer = """
      {"lines":[{"work":"Pot lights","source":"add two pot lights in the hall","trade":"electrical",
                 "qty":2,"unit":"each","credit":false,"materials":[]}]}
      """
    let (app, id) = try await cloudDraft(uid: "test-user", retry: .answer(answer, source: .inCloud),
                                         words: "Waiting for the cloud.")
    #expect(app.draftRuns[id] == nil)
    #expect(app.order(id)?.draftSource == .IN_CLOUD)
  }

  private func cloudDraft(uid: String?, retry: FakeBackend.Step, words: String) async throws -> (AppModel, String) {
    let (refresh, release) = AsyncStream<Void>.makeStream()
    defer { release.finish() }
    let backend = FakeBackend([.fail(.appCheck), retry], availability: .deviceNotEligible, refresh: {
      for await _ in refresh {}
    })
    let folder = FileManager.default.temporaryDirectory.appending(path: "sf-tests-\(UUID().uuidString)")
    let defaults = try #require(UserDefaults(suiteName: folder.lastPathComponent))
    let app = AppModel(folder: folder, defaults: defaults, backend: backend)
    app.ai = AIService(app: app, credentialClock: FakeClock())
    try #require(app.loadReadyWorkspace())
    app.remote.set("cloud_enabled", "true")
    app.config.markFetched()
    app.config.setUserCloudSwitch(true)
    app.saveAdult(true)
    app.accountUid = uid
    let job = try #require(app.jobs.first)
    let id = try #require(app.makeDraft(job: job, ask: "add two pot lights in the hall")).id

    app.ai.draft(orderId: id, cloudOnce: true)
    #expect(app.draftRuns[id]?.busyText == T("card.draftingCloud"))
    await waitUntil { app.draftRuns[id]?.busyText == words }
    #expect(app.draftRuns[id]?.busyText == words)
    #expect(backend.requests.count == 1)

    release.finish()
    await waitUntil { app.draftRuns[id]?.busyText == nil }
    #expect(app.draftRuns[id]?.busyText == nil)
    #expect(backend.refreshCount == 1)
    #expect(backend.requests.count == 2)
    return (app, id)
  }

  private func waitUntil(_ condition: () -> Bool) async {
    for _ in 0..<100 where !condition() { try? await Task.sleep(for: .milliseconds(10)) }
  }
}
