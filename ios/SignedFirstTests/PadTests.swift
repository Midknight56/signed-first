import Foundation
import SignedLogic
import Testing
@testable import Signed_First

@MainActor
struct PadTests {
  @Test func pointsCloserThanTwoUnitsAreSkippedAndTimeNeverGoesDown() {
    let pad = PadModel()
    let t0 = Date()
    pad.begin(100, 100, now: t0)
    pad.add(101, 100, now: t0.addingTimeInterval(0.01))
    pad.add(120, 100, now: t0.addingTimeInterval(0.05))
    pad.add(140, 100, now: t0.addingTimeInterval(0.02))
    pad.end()
    let flat = pad.logic[0].p
    #expect(flat.count == 9)
    #expect(Signing.strokesValid(pad.logic))
    #expect(flat[2] == 0 && flat[5] == 50 && flat[8] >= 50)
  }

  @Test func theStrokeCapsHold() {
    let pad = PadModel()
    for i in 0..<120 {
      pad.begin(i % 1000, 10)
      pad.end()
    }
    #expect(pad.logic.count == 100)
    pad.clear()
    pad.begin(0, 0)
    for i in 1..<1500 { pad.add(i % 1000, (i * 7) % 1000) }
    #expect(pad.logic[0].p.count / 3 <= 1000)
    #expect(Signing.strokesValid(pad.logic))
  }

  @Test func aShortOrNarrowSignatureDoesNotPass() {
    let pad = PadModel()
    pad.begin(100, 100)
    for i in 1..<8 { pad.add(100 + i * 10, 100) }
    #expect(!pad.passes)
    pad.add(500, 200)
    #expect(pad.passes)
  }
}
