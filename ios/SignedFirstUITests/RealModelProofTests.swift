import XCTest

/// One real call on the device model and one on a cloud model, with no scripted answers. It skips itself unless the
/// App Check debug token is in its own environment. The token goes to the app by launch environment and is never
/// shown, logged or put in a picture.
@MainActor
final class RealModelProofTests: XCTestCase {
  override func setUp() { continueAfterFailure = false }

  private func any(_ app: XCUIApplication, _ id: String) -> XCUIElement { app.descendants(matching: .any)[id].firstMatch }

  private func shot(_ app: XCUIApplication, _ name: String) {
    checkNoSlots(app, name)
    let a = XCTAttachment(screenshot: app.screenshot())
    a.name = name
    a.lifetime = .keepAlways
    add(a)
    if let dir = ProcessInfo.processInfo.environment["PROOF_SHOTS"] {
      try? app.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: dir).appending(path: "\(name).png"))
    }
  }

  func testOneDeviceDraftThenOneCloudClauseRead() throws {
    guard let token = ProcessInfo.processInfo.environment["FIRAAppCheckDebugToken"], !token.isEmpty else {
      throw XCTSkip("FIRAAppCheckDebugToken is not in the test environment")
    }
    let app = XCUIApplication()
    app.launchEnvironment["FIRAAppCheckDebugToken"] = token
    // No -fakeModel: the real backend answers. -reset and -seed only prepare the local workspace.
    app.launchArguments = ["-reset", "-seed", "-screen", "ask", "-AppleLocale", "en_CA", "-AppleLanguages", "(en)"]
    app.launch()

    // The device call: a draft from the contractor's note.
    let box = app.descendants(matching: .any).matching(NSPredicate(format: "elementType == %d OR elementType == %d", XCUIElement.ElementType.textView.rawValue, XCUIElement.ElementType.textField.rawValue)).firstMatch
    let opened = box.waitForExistence(timeout: 30)
    if !opened { shot(app, "R00-no-ask-box") }
    XCTAssertTrue(opened, "the ask box did not open")
    box.tap()
    box.typeText("add two pot lights in the hall, client supplies fixtures, adds one day")
    app.buttons["ask-draft"].tap()
    let device = app.buttons["On this device"].firstMatch
    XCTAssertTrue(device.waitForExistence(timeout: 120), "no draft came back with the On this device chip; the screen shows: \(app.staticTexts.allElementsBoundByIndex.prefix(12).map(\.label))")
    shot(app, "R01-device-draft")

    // The cloud call: "Read my clause" asks the cloud first. The preview sheet shows the exact words; sending them is the
    // one cloud call. (The second reader also runs on a cloud model after the draft; see docs/LOG-IOS.md.)
    // The draft opens the price card, a task screen with no tab bar (PriceCardScreen.swift); Back brings the tabs back.
    app.navigationBars.buttons.firstMatch.tap()
    XCTAssertTrue(app.tabBars.buttons["Settings"].waitForExistence(timeout: 10), "the tab bar did not come back")
    app.tabBars.buttons["Settings"].tap()
    let clauseRow = app.buttons["Contract clause"].firstMatch
    XCTAssertTrue(clauseRow.waitForExistence(timeout: 15), "Settings has no Contract clause row")
    clauseRow.tap()
    let clauseBox = app.descendants(matching: .any).matching(NSPredicate(format: "elementType == %d OR elementType == %d", XCUIElement.ElementType.textView.rawValue, XCUIElement.ElementType.textField.rawValue)).firstMatch
    XCTAssertTrue(clauseBox.waitForExistence(timeout: 15), "the clause box did not open")
    clauseBox.tap()
    clauseBox.typeText("Changes to the Work. No change will be carried out until the Contractor and the Owner have both signed a written change order. Each change order will state the change in the Contract Price and the change in the Contract Time.")
    app.buttons["clause-read"].tap()
    // The 18 or older question comes once, before the first cloud send.
    let yes = app.alerts.buttons["Yes"]
    if yes.waitForExistence(timeout: 10) { yes.tap() }
    let send = app.buttons["Send these words"]
    XCTAssertTrue(send.waitForExistence(timeout: 30), "the cloud was not on: no preview sheet came up")
    shot(app, "R02-clause-preview")
    send.tap()
    let found = app.staticTexts["Requirements found in this text"]
    let answered = found.waitForExistence(timeout: 120)
    shot(app, "R03-clause-cloud-answer")
    XCTAssertTrue(answered, "the cloud gave no clause cards; the screen shows: \(app.staticTexts.allElementsBoundByIndex.prefix(14).map(\.label))")

    // The ledger counts both calls. Its runs list names the source and the model of each answer.
    app.navigationBars.buttons.firstMatch.tap() // back to Settings: the keyboard goes away and the tab bar shows
    let ledgerTab = app.tabBars.buttons["Ledger"]
    XCTAssertTrue(ledgerTab.waitForExistence(timeout: 10), "the tab bar is still hidden")
    ledgerTab.tap()
    let clauseLedger = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'the cloud first'")).firstMatch
    let rowThere = clauseLedger.waitForExistence(timeout: 15)
    if !rowThere { shot(app, "R04-no-ledger-row") }
    XCTAssertTrue(rowThere, "the ledger has no Contract clause row")
    sleep(2)
    shot(app, "R04-ledger")
    clauseLedger.tap()
    let cloudRun = app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'In the cloud'")).firstMatch
    XCTAssertTrue(cloudRun.waitForExistence(timeout: 15), "the ledger run does not say In the cloud")
    XCTAssertTrue(cloudRun.label.contains("gemini"), "the ledger run names no cloud model: \(cloudRun.label)")
    shot(app, "R05-ledger-cloud-run")
  }
}
