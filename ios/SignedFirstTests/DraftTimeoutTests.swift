import Foundation
import HybridKit
import HybridKitTesting
import Testing
@testable import Signed_First

/// A device draft past its time (45 s, lead pick 18 Nov; web world.ts deviceTimeoutMs and draft-retry.test.ts) is a
/// runaway cut off by the clock: one retry on the device with the short answer rule first, the card says it is trying
/// once more, then the draft fails.
@MainActor
struct DraftTimeoutTests {
  let ask = "add two pot lights in the hall, client supplies fixtures, adds one day"

  func wait(_ done: () -> Bool) async {
    for _ in 0..<100 where !done() { try? await Task.sleep(for: .milliseconds(20)) }
  }

  @Test func theDeviceTimeForADraftIs45Seconds() {
    let app = readyModel()
    #expect(app.ai.spec(.scopeDraft).deviceTimeout == .seconds(45))
  }

  @Test func aDeviceTimeoutGetsOneRetryOnTheDeviceAndTheCardSaysSo() async {
    let app = readyModel()
    let o = app.makeDraft(job: app.jobs[0], ask: ask)!
    // Both calls run past the (shortened) time; the clock cuts each one off.
    app.ai.draftDeviceTime = .milliseconds(300)
    app.fake!.push(.slow(.seconds(2), .answer("{}", source: .onDevice)), .slow(.seconds(2), .answer("{}", source: .onDevice)))
    app.ai.draft(orderId: o.id)
    await wait { app.draftRuns[o.id]?.retrying == true }
    #expect(app.draftRuns[o.id]?.retrying == true, "the card says it is trying once more")
    #expect(app.draftRuns[o.id]?.phase == .running(onDevice: true))
    await wait { app.draftRuns[o.id]?.phase == .failed }
    let prompts = app.fake!.requests.map(\.prompt)
    #expect(prompts.count == 2, "exactly one retry")
    #expect(prompts.count == 2 && prompts[1].hasPrefix(HybridRouter.retryLine("keep the answer short, at most 6 lines")))
    #expect(app.fake!.requests.allSatisfy { $0.route == .device }, "the retry stays on the device")
  }

  @Test func aGoodRetryDrafts() async {
    let app = readyModel()
    let o = app.makeDraft(job: app.jobs[0], ask: ask)!
    app.ai.draftDeviceTime = .milliseconds(300)
    app.fake!.push(.slow(.seconds(2), .answer("{}", source: .onDevice)))
    app.ai.draft(orderId: o.id)
    await wait { app.order(o.id)?.lines.isEmpty == false && app.draftRuns[o.id] == nil }
    #expect(app.order(o.id)?.totals.totalCents == 37260)
    #expect(app.fake!.requests.filter { $0.prompt.contains("pot lights") }.count >= 2)
  }
}
