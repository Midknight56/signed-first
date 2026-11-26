import XCTest

@MainActor
final class WhatGoesUpFitTests: XCTestCase {
  func testPreviewActionsFitAtDefaultTextSize() throws {
    try checkPreviewActions("default")
  }

  func testPreviewActionsFitAtLargestTextSize() throws {
    try checkPreviewActions("largest", ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"])
  }

  private func checkPreviewActions(_ size: String, _ extra: [String] = []) throws {
    let app = XCUIApplication()
    // An ineligible device opens the preview. The job summary flag seeds the age answer without giving draft consent.
    app.launchArguments = ["-fakeModel", "-reset", "-seed", "-screen", "card-preview", "-gate", "ineligible",
                           "-cloud", "-standing", "job_summary", "-AppleLanguages", "(en)"] + extra
    app.launch()
    guard app.staticTexts["Words for the cloud"].waitForExistence(timeout: 15) else {
      XCTFail("The draft request preview did not open")
      return
    }
    try attachWindowScreenshot("what-goes-up-\(size)", of: app, to: self)

    // The iPhone SE has a physical Home button and a zero bottom safe area inset.
    let window = app.windows.firstMatch.frame
    for label in ["Send these words", "Do it by hand"] {
      let button = app.buttons[label]
      let exists = button.exists
      let hittable = exists && button.isHittable
      let frame = exists ? button.frame : .null
      let fits = !frame.isEmpty && window.contains(frame)
      let visible = exists && hittable && fits
      let result = "\(size), \(label): \(visible ? "yes" : "no") (exists=\(exists), hittable=\(hittable), frame=\(frame), window=\(window))"
      print(result)
      XCTAssertTrue(visible, result)
    }
  }
}
