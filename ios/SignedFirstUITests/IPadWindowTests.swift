import UIKit
import XCTest

@MainActor
final class IPadWindowTests: XCTestCase {
  func testBackClearsTheIPadWindowControls() throws {
    #if targetEnvironment(simulator)
    // Check the destination model because the app runs with the phone idiom in compatibility mode.
    let isPad = ProcessInfo.processInfo.environment["SIMULATOR_MODEL_IDENTIFIER"]?.hasPrefix("iPad") == true
      || UIDevice.current.userInterfaceIdiom == .pad
    #else
    let isPad = UIDevice.current.userInterfaceIdiom == .pad
    #endif
    try XCTSkipUnless(isPad, "Window controls are tested on iPad.")
    continueAfterFailure = false

    let app = XCUIApplication()
    app.launchArguments = ["-fakeModel", "-reset", "-seed", "-screen", "sign"]
    app.launch()

    let back = app.buttons["Back"]
    XCTAssertTrue(back.waitForExistence(timeout: 5))
    let window = app.windows.firstMatch
    XCTAssertTrue(window.exists)
    let frame = window.frame
    XCTAssertFalse(frame.isEmpty)
    let backFrame = back.frame
    XCTAssertFalse(backFrame.isEmpty)
    XCTAssertTrue(frame.contains(backFrame), "Back frame \(backFrame) is outside the app window \(frame).")
    // XCUI exposes the app window. The portrait iPad receipt puts the visible pill's
    // right and bottom edges at about 63 and 80 points, within this box.
    let controls = CGRect(x: frame.minX, y: frame.minY, width: 72, height: 84)
    try attachWindowScreenshot("iPad window controls", of: app, to: self)
    XCTAssertFalse(backFrame.intersects(controls), "Back frame \(backFrame) overlaps window controls \(controls).")
    XCTAssertLessThanOrEqual(
      backFrame.minY - controls.maxY, 24,
      "Back frame \(backFrame) is too far below window controls \(controls)."
    )
  }
}
