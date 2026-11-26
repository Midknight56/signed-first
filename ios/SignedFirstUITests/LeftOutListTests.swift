import XCTest

/// Lines a content check leaves out are listed on the price card with their own words, one chip for each reason. The
/// scripted model gives the stored answers of the shared guard cases G18 and G18b.
@MainActor
final class LeftOutListTests: XCTestCase {
  override func setUp() { continueAfterFailure = false }

  /// The screen each test ends on holds no unfilled slot.
  override func tearDown() async throws {
    await MainActor.run {
      // A test that ended the app has no screen left to check.
      let app = XCUIApplication()
      if app.state == .runningForeground { checkNoSlots(app, name) }
    }
    try await super.tearDown()
  }

  private func draft(_ ask: String, scenario: [String]) -> XCUIApplication {
    let app = XCUIApplication()
    app.launchArguments = ["-fakeModel", "-reset", "-seed", "-screen", "ask"] + scenario
    app.launch()
    let box = app.descendants(matching: .any).matching(NSPredicate(format: "elementType == %d OR elementType == %d", XCUIElement.ElementType.textView.rawValue, XCUIElement.ElementType.textField.rawValue)).firstMatch
    XCTAssertTrue(box.waitForExistence(timeout: 30), "the ask box did not open")
    box.tap()
    box.typeText(ask)
    app.buttons["ask-draft"].tap()
    return app
  }

  func testGeneratedWorkShowsPlainTextInLineEditor() {
    let source = "Please paint the door"
    let app = draft(source, scenario: ["-markedAnswer"])
    _ = app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'Paint the door'")).firstMatch.waitForExistence(timeout: 30)
    pic(app, "card")
    let line = app.buttons["scope-line-l1"]
    XCTAssertTrue(line.waitForExistence(timeout: 30), "no line; buttons: \(app.buttons.allElementsBoundByIndex.map(\.label))")
    reach(app, line).tap()

    let work = app.textFields["Work"]
    XCTAssertTrue(work.waitForExistence(timeout: 10), "no Work field; buttons: \(app.buttons.allElementsBoundByIndex.map(\.label))")
    pic(app, "line")
    XCTAssertEqual(work.value as? String, "Paint the door")
    XCTAssertTrue(app.staticTexts[source].exists)
  }

  /// A short line leaves a gap between its words and its price; a tap in that gap opens the line too.
  func testATapInTheGapOfAShortLineOpensIt() {
    let app = draft("Please paint the door", scenario: ["-markedAnswer"])
    let line = app.buttons["scope-line-l1"]
    XCTAssertTrue(line.waitForExistence(timeout: 30))
    reach(app, line).coordinate(withNormalizedOffset: CGVector(dx: 0.6, dy: 0.3)).tap()
    XCTAssertTrue(app.textFields["Work"].waitForExistence(timeout: 10), "a tap in the gap opened nothing")
  }

  func testTheClientPartCountCanBeEnteredAndCleared() {
    let app = draft("add two pot lights in the hall, client supplies fixtures, adds one day", scenario: [])
    let line = app.buttons["scope-line-l1"]
    XCTAssertTrue(line.waitForExistence(timeout: 30))
    XCTAssertTrue(line.label.contains("Pot light fixture, client supplies"))

    reach(app, line).tap()
    let count = app.textFields.matching(identifier: "How many").element(boundBy: 1)
    XCTAssertTrue(count.waitForExistence(timeout: 10))
    XCTAssertEqual(count.value as? String ?? "", "")
    reach(app, count).tap()
    count.typeText("3")
    reach(app, app.buttons["Done"]).tap()
    XCTAssertTrue(line.waitForExistence(timeout: 10))
    XCTAssertTrue(line.label.contains("Pot light fixture x 3, client supplies"))

    reach(app, line).tap()
    XCTAssertTrue(count.waitForExistence(timeout: 10))
    XCTAssertEqual(count.value as? String, "3")
    reach(app, count).tap()
    count.typeText(XCUIKeyboardKey.delete.rawValue)
    reach(app, app.buttons["Done"]).tap()
    XCTAssertTrue(line.waitForExistence(timeout: 10))
    XCTAssertTrue(line.label.contains("Pot light fixture, client supplies"))
  }

  /// With PICS set (the picture runs), the screen is saved by name, so before and after can be compared.
  private func pic(_ app: XCUIApplication, _ name: String) {
    guard let dir = ProcessInfo.processInfo.environment["PICS"], !dir.isEmpty else { return }
    try? app.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: dir).appending(path: "\(name).png"))
  }

  private func shot(_ name: String) {
    let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
    a.name = name
    a.lifetime = .keepAlways
    add(a)
    if let dir = ProcessInfo.processInfo.environment["PROOF_SHOTS"] {
      try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: dir).appending(path: "\(name).png"))
    }
  }

  private func words(_ app: XCUIApplication, _ text: String) -> XCUIElement {
    app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", text)).firstMatch
  }

  /// Scrolls until the button can be tapped: the left out list sits under the page card, below the pinned bar at load.
  private func reach(_ app: XCUIApplication, _ e: XCUIElement) -> XCUIElement {
    // On screen is not enough: the bar covers the bottom of the list, and a tap there lands on the bar.
    let bar = app.otherElements["pinned-bar"].firstMatch
    let clear = { e.isHittable && (!bar.exists || e.frame.maxY <= bar.frame.minY) }
    for _ in 0..<6 where !clear() { app.swipeUp(velocity: .slow) }
    return e
  }

  private func chip(_ app: XCUIApplication, _ words: String) -> XCUIElement {
    app.buttons.matching(NSPredicate(format: "label == %@", words)).firstMatch
  }

  /// G18: a client supplies line and a time line are left out, one chip each, and each opens its own words.
  func testSuppliesAndTimeLinesAreListed() {
    let app = draft("add two pot lights in the hall, client supplies fixtures, adds one day", scenario: ["-draftCase", "G18"])
    let supplies = chip(app, "1 line left out. The client supplies it; it is not work.")
    let time = chip(app, "1 line left out. It was a time, not work. Days added holds it.")
    XCTAssertTrue(supplies.waitForExistence(timeout: 30), "no supplies chip; buttons: \(app.buttons.allElementsBoundByIndex.map(\.label))")
    XCTAssertTrue(time.exists, "no time chip")
    sleep(1)
    shot("L01-left-out-list")
    reach(app, supplies).tap()
    XCTAssertTrue(words(app, "install fixtures").waitForExistence(timeout: 5), "the supplies sheet does not show the line")
    app.buttons["OK"].tap()
    reach(app, time).tap()
    XCTAssertTrue(words(app, "adds one day").waitForExistence(timeout: 5), "the time sheet does not show the line")
    shot("L02-left-out-time-sheet")
    app.buttons["OK"].tap()
  }

  /// G18b: a line that repeats a material of line 1 is left out and names that line.
  func testRepeatLineNamesTheLineItRepeats() {
    let app = draft("add two pot lights in the hall, client supplies fixtures, move the outlet by the door", scenario: ["-draftCase", "G18b"])
    let again = chip(app, "1 line left out. It repeats line 1.")
    XCTAssertTrue(again.waitForExistence(timeout: 30), "no repeat chip; buttons: \(app.buttons.allElementsBoundByIndex.map(\.label))")
    app.swipeUp() // the chip may sit under the pinned Get it signed bar until the card is scrolled
    reach(app, again).tap()
    let there = words(app, "Install fixtures").waitForExistence(timeout: 5)
    shot("L03-left-out-repeat-sheet")
    XCTAssertTrue(there, "the repeat sheet does not show the line")
  }

}
