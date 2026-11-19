import XCTest

/// Walks the installed app through its real screens, as a person would, from a list of steps in WALK (steps split by
/// "|"): tap:<id or label>, opt:<id or label> (tap only if there), type:<text>, edit:<text> (into the first text box), wait:<text>:<seconds>, gone:<text>:<seconds>, tab:<tab name>, swipe, shot:<name>, pause:<seconds>.
/// It needs no launch flag, so it can drive a Release build. It skips itself when WALK is not set.
@MainActor final class ReleaseWalkTests: XCTestCase {
  let app = XCUIApplication()

  func testWalk() throws {
    let walk = ProcessInfo.processInfo.environment["WALK"] ?? ""
    try XCTSkipIf(walk.isEmpty, "no WALK steps")
    continueAfterFailure = false
    if ProcessInfo.processInfo.environment["WALK_ATTACH"] == "1" { app.activate() } else { app.launch() }
    for (i, step) in walk.split(separator: "|").map(String.init).enumerated() {
      let parts = step.split(separator: ":", maxSplits: 2, omittingEmptySubsequences: false).map(String.init)
      let arg = parts.count > 1 ? parts[1] : ""
      let secs = parts.count > 2 ? Double(parts[2]) ?? 20 : 20
      switch parts[0] {
      case "tap":
        let e = find(arg)
        guard e.waitForExistence(timeout: 20) else { return fail(i, step) }
        if !e.isHittable { app.swipeUp() }
        e.tap()
      case "opt":
        let e = find(arg)
        if e.waitForExistence(timeout: secs == 20 ? 4 : secs) { e.tap() }
      case "edit":
        let v = app.textViews.firstMatch.exists ? app.textViews.firstMatch : app.textFields.firstMatch
        guard v.waitForExistence(timeout: 15) else { return fail(i, step) }
        v.tap()
        v.typeText(arg)
      case "tab":
        let b = app.tabBars.buttons[arg].firstMatch
        guard b.waitForExistence(timeout: 15) else { return fail(i, step) }
        b.tap()
      case "type":
        app.typeText(arg)
      case "wait":
        guard waitText(arg, secs) else { return fail(i, step) }
      case "gone":
        let start = Date()
        while hasText(arg) && Date().timeIntervalSince(start) < secs { sleep(1) }
        if hasText(arg) { return fail(i, step) }
      case "swipe":
        app.swipeUp()
      case "pause":
        sleep(UInt32(secs))
      case "shot":
        shot(arg)
      default:
        return fail(i, "unknown step \(step)")
      }
    }
    shot("end")
  }

  private func find(_ key: String) -> XCUIElement {
    let byId = app.descendants(matching: .any).matching(identifier: key).firstMatch
    if byId.exists { return byId }
    for q in [app.buttons, app.switches, app.textFields, app.textViews, app.staticTexts, app.cells, app.otherElements] {
      let m = q.matching(NSPredicate(format: "label == %@", key)).firstMatch
      if m.exists { return m }
    }
    return app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@ OR identifier == %@", key, key)).firstMatch
  }

  private func hasText(_ text: String) -> Bool {
    app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch.exists
  }

  private func waitText(_ text: String, _ secs: Double) -> Bool {
    app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch.waitForExistence(timeout: secs)
  }

  private func shot(_ name: String) {
    let a = XCTAttachment(screenshot: app.screenshot())
    a.name = name
    a.lifetime = .keepAlways
    add(a)
  }

  private func fail(_ i: Int, _ step: String) {
    shot("fail-\(i)")
    let labels = app.descendants(matching: .any).allElementsBoundByIndex.prefix(80)
      .map { "\($0.elementType.rawValue) id=\($0.identifier) label=\($0.label)" }.filter { !$0.hasSuffix("id= label=") }
    let a = XCTAttachment(string: labels.joined(separator: "\n"))
    a.name = "labels-\(i)"
    a.lifetime = .keepAlways
    add(a)
    XCTFail("step \(i) did not work: \(step)")
  }
}
