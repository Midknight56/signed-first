import XCTest

@MainActor
final class GateTests: XCTestCase {
  /// The model gate with no model ready: Try again checks again and then says so under the button, and VoiceOver
  /// reads it. Before, the press showed nothing.
  func testTryAgainWithNoModelSaysItIsStillMissing() {
    let app = XCUIApplication()
    app.launchArguments = ["-fakeModel", "-reset", "-seed", "-gate", "downloading", "-screen", "gate"]
    app.launch()
    let again = app.buttons["Try again"]
    XCTAssertTrue(again.waitForExistence(timeout: 10))
    let line = app.staticTexts["gate.still_none"]
    XCTAssertFalse(line.exists)
    again.tap()
    XCTAssertTrue(line.waitForExistence(timeout: 5))
    XCTAssertEqual(line.label, "Checked just now: still no on device model.")
  }

  /// Setup with no signal names what to do (connect once) and has no button that does nothing: the signal comes back
  /// by itself and setup goes on, so there is nothing for a Try again to retry.
  func testSetupWithNoSignalHasNoDeadButton() {
    let app = XCUIApplication()
    app.launchArguments = ["-fakeModel", "-reset", "-offline", "-screen", "setup"]
    app.launch()
    XCTAssertTrue(app.staticTexts["Connect once to finish setup."].waitForExistence(timeout: 10))
    XCTAssertFalse(app.buttons["Try again"].exists)
  }
}
