import Testing
import UIKit
@testable import Signed_First

/// The redesign's type (24 Nov 2026): Barlow for words, Barlow Condensed for titles and money, bundled so the app
/// shows it with no connection.
@MainActor
struct FontTests {
  @Test func everyFontFileRegisters() {
    #expect(Fonts.register() == [])
    for name in Fonts.files { #expect(UIFont(name: name, size: 17) != nil, "\(name) did not load") }
  }

  @Test func titlesAreCondensedAndWordsAreBarlow() {
    Fonts.register()
    #expect(UIFont(name: Fonts.condensed, size: 32)?.familyName == "Barlow Condensed")
    #expect(UIFont(name: "Barlow-Regular", size: 17)?.familyName == Fonts.body)
  }
}
