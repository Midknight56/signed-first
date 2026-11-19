import XCTest

/// A greyed main button says what is missing right under it, and a tap on the button or on that line opens the place.
@MainActor
final class GreyedButtonTests: XCTestCase {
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

  private func launch(_ screen: String, _ extra: [String] = []) -> XCUIApplication {
    let app = XCUIApplication()
    // -reset first: a screen run such as sign approves the details, and that must not leak into the next test.
    app.launchArguments = ["-fakeModel", "-reset", "-seed", "-screen", screen] + extra
    app.launch()
    return app
  }

  private func any(_ app: XCUIApplication, _ id: String) -> XCUIElement { app.descendants(matching: .any)[id].firstMatch }

  func testGreyedDraftTheExtraNamesWhatToTypeAndOutlinesTheBox() {
    let app = launch("ask")
    let reason = app.buttons["ask-fix"]
    XCTAssertTrue(reason.waitForExistence(timeout: 15), "the greyed Draft the extra gives no reason to tap")
    XCTAssertTrue(reason.label.contains("Say what the client asked for first"), "reason reads: \(reason.label)")
    XCTAssertFalse(any(app, "ask-text-needed").exists, "the box is outlined before any tap")
    app.buttons["ask-draft"].tap()
    XCTAssertTrue(any(app, "ask-text-needed").waitForExistence(timeout: 5), "a tap on the greyed button did not outline the box")
    XCTAssertTrue(app.keyboards.firstMatch.exists, "a tap on the greyed button did not bring up the keyboard")
  }

  func testGreyedReadMyClauseNamesWhatToPasteAndOpensTheBox() {
    let app = launch("clause")
    let reason = app.buttons["clause-fix"]
    XCTAssertTrue(reason.waitForExistence(timeout: 15), "the greyed Read my clause gives no reason to tap")
    XCTAssertTrue(reason.label.contains("Paste your clause first"), "reason reads: \(reason.label)")
    XCTAssertFalse(any(app, "clause-text-needed").exists, "the box is outlined before any tap")
    app.buttons["clause-read"].tap()
    XCTAssertTrue(any(app, "clause-text-needed").waitForExistence(timeout: 5), "a tap on the greyed button did not outline the box")
    XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 5), "a tap on the greyed button did not bring up the keyboard")
  }

  func testGreyedSignPointsToTheBoxThenTheNameThenTheSignature() {
    let app = launch("sign")
    let reason = app.buttons["sign-fix"]
    XCTAssertTrue(reason.waitForExistence(timeout: 15), "the greyed Sign gives no reason to tap")
    XCTAssertTrue(reason.label.contains("Tick the box first"), "reason reads: \(reason.label)")
    app.buttons["sign-go"].tap()
    XCTAssertTrue(any(app, "sign-needed-declared").waitForExistence(timeout: 5), "a tap on the greyed Sign did not outline the box")

    app.buttons["sign-declared"].tap()
    XCTAssertTrue(app.buttons["sign-fix"].label.contains("Draw your signature first"), "reason reads: \(app.buttons["sign-fix"].label)")
    app.buttons["sign-fix"].tap()
    XCTAssertTrue(any(app, "sign-needed-signature").waitForExistence(timeout: 5), "a tap on the reason did not outline the signature box")

    let name = app.textFields.firstMatch
    name.tap()
    name.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 60))
    XCTAssertTrue(app.buttons["sign-fix"].waitForExistence(timeout: 5))
    XCTAssertTrue(app.buttons["sign-fix"].label.contains("Type your name first"), "reason reads: \(app.buttons["sign-fix"].label)")
    app.buttons["sign-fix"].tap()
    XCTAssertTrue(any(app, "sign-needed-name").waitForExistence(timeout: 5), "a tap on the reason did not outline the name")
    XCTAssertTrue(app.keyboards.firstMatch.exists, "a tap on the reason did not bring up the keyboard for the name")
  }

  func testGreyedVoidItNamesTheReasonAndOpensTheField() {
    let app = launch("extra")
    XCTAssertTrue(app.buttons["More"].waitForExistence(timeout: 15))
    app.buttons["More"].tap()
    app.buttons["Void this extra"].tap()
    let reason = app.buttons["void-fix"]
    XCTAssertTrue(reason.waitForExistence(timeout: 5), "the greyed Void it gives no reason to tap")
    XCTAssertTrue(reason.label.contains("Say why first"), "reason reads: \(reason.label)")
    XCTAssertFalse(any(app, "void-why-needed").exists, "the field is outlined before any tap")
    app.buttons["void-it"].tap()
    XCTAssertTrue(any(app, "void-why-needed").waitForExistence(timeout: 5), "a tap on the greyed button did not outline the field")
    XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 5), "a tap on the greyed button did not bring up the keyboard")
  }

  /// Offline there is no place in the app to open, so the reason is plain words right under the button.
  func testGreyedLinkGoogleNamesTheMissingSignal() {
    let app = launch("account", ["-offline"])
    let reason = app.staticTexts["link-fix"]
    XCTAssertTrue(reason.waitForExistence(timeout: 15), "the greyed Link Google gives no reason")
    XCTAssertTrue(reason.label.contains("Connect to link"), "reason reads: \(reason.label)")
    let button = app.buttons["Link Google"]
    XCTAssertTrue(button.exists, "the button lost its name")
    XCTAssertFalse(button.isEnabled, "the button is not greyed offline")
    XCTAssertLessThanOrEqual(button.frame.maxY, reason.frame.minY, "the reason is not under the button")
  }

  /// While the PDF is made the button stays greyed and says so, with a spinner.
  func testGreyedSharePdfShowsProgressWords() {
    for screen in ["signed", "extra"] {
      let app = launch(screen, ["-pdfbusy"])
      let button = app.buttons.matching(NSPredicate(format: "label CONTAINS 'Making the PDF'")).firstMatch
      XCTAssertTrue(button.waitForExistence(timeout: 15), "\(screen): no progress words on the greyed Share the PDF")
      XCTAssertFalse(button.isEnabled, "\(screen): the button is not greyed while the PDF is made")
      app.terminate()
    }
  }
}
