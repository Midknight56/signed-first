import HybridKitTesting
import XCTest

extension XCTestCase {
  /// No string slot left unfilled ("{language}") on the screen in front: every label, value and placeholder it shows.
  @MainActor
  func checkNoSlots(_ app: XCUIApplication, _ screen: String, file: StaticString = #filePath, line: UInt = #line) {
    let all = app.descendants(matching: .any).allElementsBoundByIndex
    let texts = all.flatMap { [$0.label, ($0.value as? String) ?? "", $0.placeholderValue ?? ""] }
    XCTAssertEqual(UnfilledSlots.faults(texts, screen: screen), [], file: file, line: line)
  }
}
