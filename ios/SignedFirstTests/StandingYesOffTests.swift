import Foundation
import Testing
@testable import Signed_First

/// Spec B line 3803 (SF-IOS-GAPS I12): a tick on the sheet is a standing yes for that feature, "shown with an off switch
/// in Settings, Models". The switch only takes a yes back; a new yes is given on the sheet, where the words are shown.
/// As web `consent-off.test.ts` and Android `SettingsParityTest`.
@MainActor
struct StandingYesOffTests {
  @Test func listsTheStandingYesesAndTakesOneBack() {
    let app = makeModel(availability: .deviceNotEligible)
    app.saveAdult(true)
    app.prefs.standingConsent = [Feature.clauseCards.rawValue, Feature.scopeDraft.rawValue]
    app.savePrefs()
    #expect(app.ai.standingYeses() == [.scopeDraft, .clauseCards])
    app.ai.takeBackConsent(.scopeDraft)
    #expect(!app.ai.hasStandingConsent(.scopeDraft))
    #expect(!app.prefs.standingConsent.contains(Feature.scopeDraft.rawValue))
    #expect(app.ai.standingYeses() == [.clauseCards])
  }

  @Test func noYesNoSection() {
    let app = makeModel(availability: .deviceNotEligible)
    app.saveAdult(true)
    #expect(app.ai.standingYeses().isEmpty)
  }
}
