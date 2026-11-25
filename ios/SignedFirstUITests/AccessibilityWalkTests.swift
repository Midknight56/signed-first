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

  func testScreensUnderTheTabsAtTheLargestTextInDarkMode() throws {
    XCUIDevice.shared.appearance = .dark
    defer { XCUIDevice.shared.appearance = .light }
    // Each debug launch flag has a screen marker so a failed route cannot audit the tab underneath by mistake.
    let screens = [
      ("jobedit", app.navigationBars["New job"]),
      ("job", app.buttons["Job summary"]),
      ("ask", app.buttons["ask-draft"]),
      ("card", app.buttons["get-signed"]),
      ("line", app.textFields["Work"]),
      ("extra", app.buttons["More"]),
      ("sign", app.buttons["sign-declared"]),
      ("signed", app.buttons["Share the PDF"]),
      ("item", app.textFields["Name"]),
      ("rates", app.navigationBars["Business and rates"]),
      ("clause", app.buttons["clause-read"]),
      ("models", app.navigationBars["Models"]),
      ("account", app.navigationBars["Account"]),
      ("wgu", app.navigationBars["What goes up"]),
      ("delete", app.navigationBars["Delete my data"]),
      ("about", app.navigationBars["About"]),
    ]
    var faults: [String] = []
    for (screen, marker) in screens {
      launchAtLargestText("-screen", screen)
      if marker.waitForExistence(timeout: 8) {
        sleep(2)
        faults += check(screen)
      } else {
        faults.append("Could not open the \(screen) screen")
      }
      app.terminate()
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
    // The system draws the navigation bar buttons and the segments of a picker; their size is not ours to set.
    let bar = app.navigationBars.firstMatch.exists ? app.navigationBars.firstMatch.frame : .null
    let segments = app.segmentedControls.allElementsBoundByIndex.filter(\.exists).map(\.frame)
    // Skipped on purpose: the keys, Dictate and the return key of the system keyboard are the system's, not ours.
    let keyboardTop = app.keyboards.firstMatch.exists ? app.keyboards.firstMatch.frame.minY : window.maxY
    for b in buttons where hit(b) && b.frame.midY < keyboardTop {
      let f = b.frame
      let middle = CGPoint(x: f.midX, y: f.midY)
      let system = bar.contains(middle) || segments.contains { $0.contains(middle) }
      if b.label.isEmpty { faults.append("\(screen): button \(b.identifier) has no name") }
      if !system, f.width < 43.5 || f.height < 43.5 {
        faults.append("\(screen): '\(b.label.isEmpty ? b.identifier : b.label)' is \(Int(f.width)) by \(Int(f.height)) points")
      }
    }
    for kind in [app.textFields, app.textViews, app.switches, app.sliders, app.steppers, app.segmentedControls] {
      for c in kind.allElementsBoundByIndex where c.exists && hit(c) && c.label.isEmpty && (c.placeholderValue ?? "").isEmpty {
        faults.append("\(screen): \(c.elementType) \(c.identifier) has no name")
      }
    }
    // Words a person can see, above the tab bar: text that scrolls under the bar is not over it.
    let texts = app.staticTexts.allElementsBoundByIndex.filter { $0.exists && !$0.label.isEmpty && hit($0) }
      .map { ($0.label, $0.frame) }.filter { $0.1.maxY <= barTop + 1 }
      // Skipped on purpose: words half under the top bar are the list scrolled up by design (the pictures show the
      // rest of them when the list moves), not text over text.
      .filter { f in bar.isNull || !bar.intersects(f.1) || bar.contains(f.1) }
      .filter { $0.1.maxY <= keyboardTop + 1 }
    for i in texts.indices {
      for j in texts.indices where j > i {
        let (a, fa) = texts[i], (b, fb) = texts[j]
        let cross = fa.intersection(fb)
        guard !cross.isNull, cross.width > 2, cross.height > 2, !fa.contains(fb), !fb.contains(fa) else { continue }
        // Skipped on purpose: the SIGNED stamp is tilted, so its word and its time have boxes that cross while
        // every letter stays whole (checked in the pictures docs/receipts/ui-overhaul/ios-walk-extra-*.png).
        if a == "SIGNED" || b == "SIGNED" { continue }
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
      // The words on screen must move when the list is dragged (a list too long for a snapshot of every element).
      let before = onScreen()
      // Drag in the scroll view's left padding, above the tab bar and any pinned action, so no button takes the touch.
      let appWindow = app.windows.firstMatch
      let scroller = app.scrollViews.allElementsBoundByIndex.first { hit($0) }
      let scrollFrame = scroller?.frame ?? window
      let floor = min(barTop, scrollFrame.maxY, keyboardTop)
      let top = max(scrollFrame.minY, bar.isNull ? window.minY : bar.maxY)
      if floor - top > 40 {
        let origin = appWindow.coordinate(withNormalizedOffset: .zero)
        let x = scrollFrame.minX - window.minX + 8
        let low = origin.withOffset(CGVector(dx: x, dy: floor - window.minY - 60))
        let high = origin.withOffset(CGVector(dx: x, dy: top - window.minY + 12))
        low.press(forDuration: 0.1, thenDragTo: high)
        sleep(1)
        if onScreen() == before { faults.append("\(screen): no swipe reaches \(below.prefix(4).joined(separator: "; "))") }
        high.press(forDuration: 0.1, thenDragTo: low)
      } else {
        faults.append("\(screen): no room to swipe toward \(below.prefix(4).joined(separator: "; "))")
      }
    }
    return faults
  }

  private func onScreen() -> [String] {
    app.staticTexts.allElementsBoundByIndex.prefix(60).filter { $0.exists && hit($0) }.map { "\($0.label)@\(Int($0.frame.minY))" }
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
