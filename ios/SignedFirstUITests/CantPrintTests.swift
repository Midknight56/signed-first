import XCTest

/// SF-IOS-GAPS I17 (V57; Android GlyphScreenTest): a character the paper cannot print, typed in the signer's name, is
/// named under Sign, and Sign stays off; deleting it takes the line away.
@MainActor
final class CantPrintTests: XCTestCase {
  override func setUp() { continueAfterFailure = false }

  func testACharacterThatCannotPrintIsNamedUnderSign() {
    let app = XCUIApplication()
    app.launchArguments = ["-fakeModel", "-reset", "-seed", "-screen", "sign"]
    app.launch()
    let name = app.textFields.firstMatch
    XCTAssertTrue(name.waitForExistence(timeout: 15))
    let line = app.descendants(matching: .any)["sign-cantPrint"].firstMatch
    XCTAssertFalse(line.exists, "a client name that prints shows the line")
    name.tap()
    name.typeText(" ☃")
    XCTAssertTrue(line.waitForExistence(timeout: 5), "no line names the character")
    XCTAssertTrue(line.label.contains("This character cannot be printed: ☃"), "the line reads: \(line.label)")
    XCTAssertFalse(app.buttons["sign-go"].isEnabled)
    // The keyboard away and the line in view, for the picture.
    let ret = app.keyboards.buttons["return"]
    if ret.exists { ret.tap() }
    for _ in 0..<3 where !line.isHittable { app.swipeUp() }
    let shot = XCTAttachment(screenshot: app.screenshot())
    shot.name = "S-sign-cantPrint"
    shot.lifetime = .keepAlways
    add(shot)
    name.tap()
    name.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 2))
    XCTAssertFalse(line.waitForExistence(timeout: 2), "the line stays after the character is gone")
  }
}
