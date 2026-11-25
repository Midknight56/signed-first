import XCTest

/// Every tab at the largest accessibility text size in dark mode (run on the iPhone SE size simulator): no text cut off
/// or over other text, no button under 44 points, no control without a name, and no button below the screen that a
/// swipe cannot bring up.
@MainActor
final class AccessibilityWalkTests: XCTestCase {
  let app = XCUIApplication()
  static let launch = ["-fakeModel", "-reset", "-seed"]

  func testEveryTabAtTheLargestTextInDarkMode() throws {
    XCUIDevice.shared.appearance = .dark
    defer { XCUIDevice.shared.appearance = .light }
    launchAtLargestText()
    let tabs = tabNames()
    XCTAssertGreaterThan(tabs.count, 1, app.debugDescription)
    var faults: [String] = []
    for tab in tabs {
      let button = tabButton(tab)
      XCTAssertTrue(button.waitForExistence(timeout: 8), tab)
      button.tap()
      sleep(1)
      faults += check(tab)
    }
    XCTAssertEqual(faults, [])
  }

  func testMoreRowTitlesStayWholeAt320PointsWithTheLargestText() throws {
    continueAfterFailure = false
    launchAtLargestText("-screen", "settings", "-width", "320")
    XCTAssertTrue(app.navigationBars["Settings"].waitForExistence(timeout: 8))
    let scroll = app.scrollViews.firstMatch
    XCTAssertTrue(scroll.exists)
    XCTAssertEqual(scroll.frame.width, 320, accuracy: 1)
    let top = max(scroll.frame.minY, app.navigationBars.firstMatch.frame.maxY)
    let bottom = min(scroll.frame.maxY, app.tabBars.firstMatch.frame.minY)
    let visible = CGRect(x: scroll.frame.minX, y: top, width: scroll.frame.width, height: bottom - top)
    let rows = [
      ("tune", "Business and rates"), ("menu_book", "Price book"), ("description", "Contract clause"),
      ("memory", "Models"), ("account_circle", "Account"), ("cloud_upload", "What goes up"),
      ("receipt_long", "Ledger"), ("delete", "Delete my data"), ("info", "About"), ("back_hand", "Privacy"),
    ]
    for (icon, title) in rows {
      // By the row's name, not its words: the tab bar has a Ledger button too.
      let row = scroll.descendants(matching: .any)["more.link.\(icon)"].firstMatch
      XCTAssertTrue(row.exists, title)
      for _ in 0..<16 where !visible.insetBy(dx: -1, dy: -1).contains(row.frame) {
        drag(in: scroll, within: visible, up: row.frame.maxY > visible.maxY)
      }
      let lines = try readLines(row, in: app, within: visible)
      let words = Set(lines.flatMap { $0.split(whereSeparator: \.isWhitespace) })
      for word in title.split(separator: " ") {
        XCTAssertTrue(words.contains(word), "\(title): \(word) is missing from \(lines)")
      }
    }
  }

  private func launchAtLargestText(_ flags: String...) {
    app.launchArguments = Self.launch + ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"] + flags
    app.launch()
  }

  private func drag(in scroll: XCUIElement, within visible: CGRect, up: Bool) {
    let origin = scroll.coordinate(withNormalizedOffset: .zero)
    let start = origin.withOffset(CGVector(dx: visible.midX - scroll.frame.minX,
                                          dy: (up ? visible.midY + visible.height / 8 : visible.midY - visible.height / 8) - scroll.frame.minY))
    start.press(forDuration: 0.05, thenDragTo: start.withOffset(CGVector(dx: 0, dy: (up ? -1 : 1) * visible.height / 4)))
  }

  private func check(_ screen: String) -> [String] {
    var faults: [String] = []
    let window = app.windows.firstMatch.frame
    let tabs = tabNames()
    // A pinned bar (solid paper over the scrolled list) ends the visible area like the tab bar does.
    let pinned = app.otherElements["pinned-bar"].firstMatch
    let barTop = min(tabs.map { tabButton($0).frame.minY }.min() ?? window.maxY, pinned.exists ? pinned.frame.minY : window.maxY)
    let buttons = app.buttons.allElementsBoundByIndex.filter(\.exists)
    for b in buttons where hit(b) {
      let f = b.frame
      if b.label.isEmpty { faults.append("\(screen): button \(b.identifier) has no name") }
      if f.width < 43.5 || f.height < 43.5 {
        faults.append("\(screen): '\(b.label.isEmpty ? b.identifier : b.label)' is \(Int(f.width)) by \(Int(f.height)) points")
      }
    }
    for kind in [app.textFields, app.switches, app.sliders, app.steppers, app.segmentedControls] {
      for c in kind.allElementsBoundByIndex where c.exists && hit(c) && c.label.isEmpty && (c.placeholderValue ?? "").isEmpty {
        faults.append("\(screen): \(c.elementType) \(c.identifier) has no name")
      }
    }
    // Words a person can see, above the tab bar: text that scrolls under the bar is not over it.
    let texts = app.staticTexts.allElementsBoundByIndex.filter { $0.exists && !$0.label.isEmpty && hit($0) }
      .map { ($0.label, $0.frame) }.filter { $0.1.maxY <= barTop + 1 }
    for i in texts.indices {
      for j in texts.indices where j > i {
        let (a, fa) = texts[i], (b, fb) = texts[j]
        let cross = fa.intersection(fb)
        guard !cross.isNull, cross.width > 2, cross.height > 2, !fa.contains(fb), !fb.contains(fa) else { continue }
        faults.append("\(screen): '\(a.prefix(30))' is over '\(b.prefix(30))'")
      }
    }
    do {
      try app.performAccessibilityAudit(for: [.dynamicType, .textClipped, .sufficientElementDescription]) { issue in
        // An issue with no element, or on one under a sheet or the tab bar, is the system's view of scrolled text.
        guard let element = issue.element, element.exists, self.hit(element), element.frame.maxY <= barTop + 1 else { return true }
        // The top bar caps how far the sync chip grows; a press and hold shows its words large instead.
        let middle = CGPoint(x: element.frame.midX, y: element.frame.midY)
        if issue.auditType == .dynamicType, self.app.navigationBars.firstMatch.frame.contains(middle),
           self.app.buttons["sync-chip"].firstMatch.frame.contains(middle) { return true }
        faults.append("\(screen): \(issue.compactDescription) on '\(element.label.prefix(40))'")
        return true
      }
    } catch {
      faults.append("\(screen): the audit did not run: \(error)")
    }
    // When the screen does not move on a swipe, buttons below it can never be reached.
    let below = buttons.filter { !hit($0) && $0.frame.minY >= window.maxY - 1 && !tabs.contains($0.label) }
      .map { $0.identifier.isEmpty ? $0.label : $0.identifier }.filter { !$0.isEmpty }
    if !below.isEmpty {
      let before = seen()
      app.swipeUp()
      sleep(1)
      if seen() == before { faults.append("\(screen): no swipe reaches \(below.prefix(4).joined(separator: "; "))") }
      app.swipeDown()
    }
    return faults
  }

  private func seen() -> [String] {
    app.descendants(matching: .any).allElementsBoundByIndex.prefix(400).filter { $0.exists && hit($0) }
      .map { "\($0.label)@\(Int($0.frame.minY))" }
  }

  /// The kit tab bar's `tab.` buttons, the system tab bar's, or a row of buttons at the bottom with one selected.
  private func tabNames() -> [String] {
    let kit = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'tab.'")).allElementsBoundByIndex.map(\.identifier)
    if !kit.isEmpty { return kit }
    let system = app.tabBars.buttons.allElementsBoundByIndex.map(\.label)
    if !system.isEmpty { return system }
    let row = bottomRow()
    return row.contains(where: \.isSelected) ? row.map(\.label) : []
  }

  private func bottomRow() -> [XCUIElement] {
    let window = app.windows.firstMatch.frame
    let low = app.buttons.allElementsBoundByIndex
      .filter { $0.exists && !$0.label.isEmpty && $0.frame.minY > window.maxY - 140 && $0.frame.maxY <= window.maxY + 1 }
    // The tab row is the lowest line of buttons; rows of a list that end near the bottom sit above it.
    guard let line = low.map(\.frame.midY).max() else { return [] }
    return low.filter { abs($0.frame.midY - line) < 15 }
  }

  /// A person can tap it: on screen and not under something. An element half off the screen has no point to tap.
  private func hit(_ e: XCUIElement) -> Bool {
    guard e.exists else { return false }
    let f = e.frame
    return !f.isEmpty && app.windows.firstMatch.frame.contains(CGPoint(x: f.midX, y: f.midY)) && e.isHittable
  }

  private func tabButton(_ name: String) -> XCUIElement {
    if name.hasPrefix("tab.") { return app.buttons[name] }
    if app.tabBars.firstMatch.exists { return app.tabBars.buttons[name] }
    return bottomRow().first { $0.label == name } ?? app.buttons[name].firstMatch
  }
}
