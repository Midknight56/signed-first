import XCTest

/// The sync chip in the top bar opens What goes up (spec B 3.0, Android Frame.kt onSyncClick, web `#/wgu`), from the
/// home screen and from a screen deep in an order.
@MainActor
final class SyncChipTests: XCTestCase {
  override func setUp() { continueAfterFailure = false }

  func openFromChip(_ screen: String?) {
    let app = XCUIApplication()
    app.launchArguments = ["-fakeModel", "-reset", "-seed"] + (screen.map { ["-screen", $0] } ?? [])
    app.launch()
    let chip = app.buttons["sync-chip"].firstMatch
    XCTAssertTrue(chip.waitForExistence(timeout: 15), "no sync chip to tap")
    chip.tap()
    XCTAssertTrue(app.navigationBars["What goes up"].waitForExistence(timeout: 5), "the chip did not open What goes up")
    checkNoSlots(app, "What goes up from \(screen ?? "home")")
  }

  func testTheChipOpensWhatGoesUpFromHome() { openFromChip(nil) }

  func testTheChipOpensWhatGoesUpFromThePriceCard() { openFromChip("card") }
}
