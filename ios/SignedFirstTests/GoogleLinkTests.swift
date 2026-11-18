import Foundation
import HybridKit
import SignedLogic
import Testing
@testable import Signed_First

/// A Google link with a scripted answer.
final class FakeGoogleLinker: GoogleLinker {
  var answer: LinkOutcome = .linked(email: "maker@example.com")
  private(set) var calls = 0
  func link() async -> LinkOutcome {
    calls += 1
    return answer
  }
}

/// SF-IOS-GAPS I6, spec 3.19 Account (web `ui/screens/more.tsx`, Android `data/LinkGoogle.kt`): Link Google opens the
/// picker and links. An account that already has its own jobs shows account.used, and this device keeps its own sign
/// in. link_google_start, then link_google_done with success, cancelled or failed.
@MainActor
struct GoogleLinkTests {
  func rig(_ answer: LinkOutcome) -> (AppModel, FakeGoogleLinker) {
    let app = makeModel()
    let linker = FakeGoogleLinker()
    linker.answer = answer
    app.linker = linker
    return (app, linker)
  }

  func done(_ app: AppModel) -> [TelemetryValue?] { app.telemetry.ring.filter { $0.name == "link_google_done" }.map { $0.params["outcome"] } }

  @Test func aLinkThatWorksShowsTheEmail() async {
    let (app, linker) = rig(.linked(email: "maker@example.com"))
    #expect(await app.linkGoogle() == .linked(email: "maker@example.com"))
    #expect(linker.calls == 1)
    #expect(app.linkedEmail == "maker@example.com")
    #expect(app.telemetry.ring.contains { $0.name == "link_google_start" })
    #expect(done(app) == [.word("success")])
  }

  @Test func anAccountInUseKeepsThisSignIn() async {
    let (app, _) = rig(.inUse)
    #expect(await app.linkGoogle() == .inUse)
    #expect(app.linkedEmail == nil)
    #expect(done(app) == [.word("failed")])
    #expect(T("account.used").hasPrefix("This Google account already has its own jobs."))
  }

  @Test func closingThePickerIsCancelled() async {
    let (app, _) = rig(.cancelled)
    #expect(await app.linkGoogle() == .cancelled)
    #expect(app.linkedEmail == nil && done(app) == [.word("cancelled")])
  }

  @Test func withNoLinkerItFails() async {
    let app = makeModel()
    #expect(await app.linkGoogle() == .failed)
    #expect(done(app) == [.word("failed")])
  }

  @Test func theScreenTitleIsAccount() {
    #expect(AccountScreen.titleKey == "account.title")
    #expect(T("account.title") == "Account")
  }
}
