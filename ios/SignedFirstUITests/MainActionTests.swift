import XCTest

/// The main action of a screen is on screen when it opens, with no scroll, on the smallest iPhone.
@MainActor
final class MainActionTests: XCTestCase {
  override func setUp() { continueAfterFailure = false }

  func testPriceCardShowsGetItSignedAtLoad() {
    let app = XCUIApplication()
    app.launchArguments = ["-fakeModel", "-reset", "-seed", "-screen", "card"]
    app.launch()
    let button = app.buttons["Get it signed"]
    XCTAssertTrue(button.waitForExistence(timeout: 15), "no Get it signed button")
    sleep(2)
    let shot = XCTAttachment(screenshot: app.screenshot())
    shot.name = "card-at-load"
    shot.lifetime = .keepAlways
    add(shot)
    let window = app.windows.firstMatch.frame
    let bottom = app.tabBars.firstMatch.exists ? app.tabBars.firstMatch.frame.minY : window.maxY
    let f = button.frame
    XCTAssertTrue(f.minY >= window.minY && f.maxY <= bottom,
                  "Get it signed spans \(f.minY) to \(f.maxY); the visible area ends at \(bottom)")
    XCTAssertTrue(button.isHittable, "Get it signed cannot be tapped at load")

    // The redesign pins Client said no in the bar under Get it signed, so it is in reach at load and after a scroll.
    let no = app.buttons["Client said no"]
    XCTAssertTrue(no.exists, "no Client said no button")
    XCTAssertGreaterThanOrEqual(no.frame.minY, button.frame.maxY, "Client said no is not under Get it signed in the bar")
    for _ in 0..<6 { app.swipeUp(velocity: .fast) }
    sleep(2)
    XCTAssertTrue(no.isHittable, "Client said no cannot be tapped after a scroll")
    XCTAssertLessThanOrEqual(no.frame.maxY, app.windows.firstMatch.frame.maxY, "Client said no runs off the screen")
  }

  /// A greyed Get it signed says what is missing and a tap opens that place: here the details to check.
  func testGreyedGetItSignedOpensTheDetailsToCheck() {
    let app = XCUIApplication()
    app.launchArguments = ["-fakeModel", "-reset", "-seed", "-screen", "card"]
    app.launch()
    let reason = app.buttons["sign-fix"]
    XCTAssertTrue(reason.waitForExistence(timeout: 15), "the greyed button gives no reason to tap")
    XCTAssertTrue(reason.label.contains("Check the details first"), "reason reads: \(reason.label)")
    app.buttons["get-signed"].tap()
    XCTAssertTrue(app.buttons["These details are right"].waitForExistence(timeout: 5), "a tap on the greyed button did not open the details")
    // Each material says who supplies it (spec 3.8, web draft.tsx details sheet).
    let supplies = app.staticTexts.containing(NSPredicate(format: "label BEGINSWITH %@", "Who supplies it")).firstMatch
    XCTAssertTrue(supplies.exists, "no Who supplies it row on the details sheet")
  }

  /// No unfilled word form, like "{n|draft|drafts}", reaches the screen.
  func testNoUnfilledWordsOnHomeAndCard() {
    for screen in ["home", "card"] {
      let app = XCUIApplication()
      app.launchArguments = ["-fakeModel", "-reset", "-seed", "-screen", screen]
      app.launch()
      // The price card is a task screen with no tab bar (the redesign): wait for its pinned button instead.
      let ready = screen == "card" ? app.buttons["Get it signed"] : app.tabBars.firstMatch
      XCTAssertTrue(ready.waitForExistence(timeout: 15), "\(screen): did not open")
      sleep(2)
      let raw = app.descendants(matching: .any).allElementsBoundByIndex.map(\.label).filter { $0.contains("{") }
      XCTAssertEqual(raw, [], "\(screen): unfilled words on screen")
      checkNoSlots(app, screen)
      app.terminate()
    }
  }
}
