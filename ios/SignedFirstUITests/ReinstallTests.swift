import XCTest

/// A reinstall keeps the keychain, where Firebase keeps its sign in, but not the app's files. The reinstall check runs
/// this twice with REINSTALL_CHECK=1: on a clean install, then on a reinstall with the keychain kept. Each time the
/// first run goes through setup to the tabs, and no sync clash sheet may show over the new setup (there is no account
/// version to take). It needs no launch flag, so it drives a Release build.
@MainActor final class ReinstallTests: XCTestCase {
  let app = XCUIApplication()
  nonisolated(unsafe) static let onward = #/(?i)^(skip|get started|start|continue|next|done|ok|allow|not now|use|save|got it|agree|begin|create|finish)/#
  nonisolated(unsafe) static let risky = #/(?i)delete|erase|reset|remove|sign out|clear|forget|wipe|close account|restore|link google|link apple|sign in/#

  func testNoSyncClashAfterAReinstall() throws {
    try XCTSkipIf(ProcessInfo.processInfo.environment["REINSTALL_CHECK"] != "1", "reinstall check only")
    app.launch()
    let clash = app.descendants(matching: .any)["conflict.sheet"].firstMatch
    for _ in 0..<30 where !atTabs() {
      XCTAssertFalse(clash.exists, "a sync clash sheet during a fresh setup")
      sleep(1)
      fillFields()
      // A long setup form keeps more fields and its button below the screen.
      for _ in 0..<3 { app.swipeUp(); fillFields() }
      // A status chip ("Saved") is not a step of the setup.
      let all = app.buttons.allElementsBoundByIndex.filter { $0.exists && $0.isHittable && !$0.isSelected && !$0.identifier.hasSuffix("chip") }
      let buttons = all.filter(\.isEnabled)
      if let next = buttons.last(where: { $0.label.contains(Self.onward) }) ?? buttons.last(where: { $0.identifier.hasSuffix("start") }) {
        next.tap()
      } else if all.contains(where: { $0.label.contains(Self.onward) }) {
        // The next button waits for a choice: make the first one.
        buttons.first(where: { !$0.isSelected && !$0.label.contains(Self.risky) && !$0.label.contains(Self.onward) })?.tap()
      } else {
        app.swipeUp()
      }
    }
    XCTAssertTrue(atTabs(), "the first run did not reach the tabs:\n\(app.debugDescription)")
    // Sync on, as a person who keeps their list in their account: the setup goes up, and a reinstall that took the
    // last install's sign in would clash with that install's records.
    turnOnSync()
    XCTAssertFalse(clash.waitForExistence(timeout: 30), "a sync clash sheet after a fresh setup")
  }

  /// The "Sync my ..." switch on the More or Settings tab, then the yes it asks for.
  private func turnOnSync() {
    let tab = app.buttons.matching(NSPredicate(format: "identifier IN %@ OR label IN %@", ["tab.more", "tab.settings"], ["More", "Settings"]))
      .allElementsBoundByIndex.max { $0.frame.minY < $1.frame.minY }
    guard let tab else { return XCTFail("no More or Settings tab") }
    tab.tap()
    // A system switch, or a button that reads as one (value On or Off).
    let sync = app.descendants(matching: .any).matching(NSPredicate(format: "(elementType == %d OR elementType == %d) AND label BEGINSWITH 'Sync my'",
                                                                    XCUIElement.ElementType.switch.rawValue, XCUIElement.ElementType.button.rawValue)).firstMatch
    for _ in 0..<8 where !(sync.exists && sync.isHittable) {
      if sync.exists && sync.frame.minY < 0 { app.swipeDown() } else { app.swipeUp() }
    }
    // No switch: this app syncs every row to the account once signed in, so there is nothing to turn on.
    guard sync.exists else { return print("no Sync my ... switch: sync is always on here") }
    let isOn = { ["1", "On"].contains(sync.value as? String ?? "") }
    if !isOn() { sync.tap() }
    sleep(1)
    let yes = app.buttons.matching(NSPredicate(format: "label BEGINSWITH[c] 'Enable sync' OR label BEGINSWITH[c] 'Turn on' OR label BEGINSWITH[c] 'Sync'")).allElementsBoundByIndex
      .last { $0.exists && $0.isHittable && $0.elementType == .button }
    if let yes, !isOn() { yes.tap() }
  }

  /// The kit tab bar, the system tab bar, or a bottom row of buttons with one selected.
  private func atTabs() -> Bool {
    if app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'tab.'")).firstMatch.exists { return true }
    if app.tabBars.buttons.firstMatch.exists { return true }
    let bottom = app.windows.firstMatch.frame.maxY - 140
    return app.buttons.allElementsBoundByIndex.contains { $0.exists && $0.isSelected && $0.frame.minY > bottom }
  }

  /// Text in every empty field on screen, typed only once the field holds the keyboard.
  private func fillFields() {
    for field in app.textFields.allElementsBoundByIndex where field.exists && field.isHittable {
      let value = field.value as? String ?? ""
      guard value.isEmpty || value == field.placeholderValue else { continue }
      field.tap()
      guard app.keyboards.firstMatch.waitForExistence(timeout: 3),
            field.value(forKey: "hasKeyboardFocus") as? Bool == true else { continue }
      let hint = field.placeholderValue ?? ""
      field.typeText(hint.contains(where: { $0.isNumber || $0 == "$" }) ? "12" : "Harbour 12")
    }
    if app.keyboards.firstMatch.exists {
      let done = app.keyboards.buttons.allElementsBoundByIndex.last { ["Return", "return", "Done", "done"].contains($0.label) }
      if let done { done.tap() } else { app.typeText("\n") }
    }
  }
}
