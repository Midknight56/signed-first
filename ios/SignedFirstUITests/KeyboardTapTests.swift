import XCTest

/// With the keyboard up, each button between the top of the screen and the keyboard takes its own tap: it is the
/// element under its hit point, and the tap does not move the tab bar to another tab. Web phones lost 29 of 30 such
/// taps to the tab bar; this is the iPhone proof.
@MainActor
final class KeyboardTapTests: XCTestCase {
  func testEveryButtonAboveTheKeyboardTakesItsTapOnAsk() {
    XCTAssertEqual(missedTaps(screen: "ask"), [])
  }

  func testEveryButtonAboveTheKeyboardTakesItsTapOnANewJob() {
    XCTAssertEqual(missedTaps(screen: "jobedit"), [])
  }

  /// Opens the screen once to list its buttons, then opens it fresh for each button, focuses the field and taps it.
  private func missedTaps(screen: String, field: String? = nil, first opener: String? = nil) -> [String] {
    continueAfterFailure = false
    let first = focused(screen: screen, field: field, opener: opener)
    let names = visibleButtons(first).map(\.name)
    XCTAssertFalse(names.isEmpty, "no button above the keyboard")
    var missed = underTheTabBar(first)
    for (index, name) in names.enumerated() {
      let app = focused(screen: screen, field: field, opener: opener)
      let tab = selectedTab(app)
      let buttons = visibleButtons(app)
      guard index < buttons.count, buttons[index].name == name else {
        missed.append("\(name): not found the second time")
        continue
      }
      buttons[index].element.tap()
      if let now = selectedTab(app), now != tab { missed.append("\(name): went to the tab bar") }
    }
    return missed
  }

  private func focused(screen: String, field: String?, opener: String?) -> XCUIApplication {
    let app = XCUIApplication()
    app.launchArguments = ["-fakeModel", "-reset", "-seed", "-screen", screen]
    app.launch()
    if let opener {
      XCTAssertTrue(app.buttons[opener].waitForExistence(timeout: 10))
      app.buttons[opener].tap()
    }
    // The first field on the screen when it has no name.
    let input = field.map { app.textFields[$0].exists ? app.textFields[$0] : app.textViews[$0] } ?? (app.textFields.firstMatch.exists ? app.textFields.firstMatch : app.textViews.firstMatch)
    XCTAssertTrue(input.waitForExistence(timeout: 10))
    input.tap()
    XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 5), "the keyboard did not open")
    // Read the buttons only when the keyboard has stopped moving, so a button at its edge counts the same each time.
    var top = app.keyboards.firstMatch.frame.minY
    for _ in 0..<20 {
      Thread.sleep(forTimeInterval: 0.25)
      let now = app.keyboards.firstMatch.frame.minY
      if now == top { break }
      top = now
    }
    return app
  }

  private func selectedTab(_ app: XCUIApplication) -> String? {
    let tab = app.tabBars.buttons.matching(NSPredicate(format: "selected == true")).firstMatch
    return tab.exists ? tab.label : nil
  }

  /// The app's own buttons (the keyboard is in its own window) that lie whole between the screen top and the keyboard.
  private func buttonsAboveTheKeyboard(_ app: XCUIApplication) -> [XCUIElement] {
    let window = app.windows.firstMatch.frame
    let keyboardTop = app.keyboards.firstMatch.frame.minY
    let tabNames = app.tabBars.buttons.allElementsBoundByIndex.map(\.label)
    return app.windows.firstMatch.buttons.allElementsBoundByIndex.filter { button in
      let frame = button.frame
      return !tabNames.contains(button.label) && !frame.isEmpty && frame.minY >= window.minY && frame.maxY <= keyboardTop
    }
  }

  /// The buttons a person can tap now: a button under a full screen sheet is not on this screen.
  private func visibleButtons(_ app: XCUIApplication) -> [(name: String, element: XCUIElement)] {
    buttonsAboveTheKeyboard(app).filter(\.isHittable).map { button in
      (button.identifier.isEmpty ? button.label : button.identifier, button)
    }
  }

  /// A button that the tab bar, on top, covers in part or whole.
  private func underTheTabBar(_ app: XCUIApplication) -> [String] {
    let tabs = app.tabBars.buttons.allElementsBoundByIndex
      .filter(\.isHittable).map(\.frame)
    return buttonsAboveTheKeyboard(app).filter { button in
      !button.isHittable && tabs.contains { $0.intersects(button.frame) }
    }.map { "\($0.identifier.isEmpty ? $0.label : $0.identifier): covered by the tab bar" }
  }
}
