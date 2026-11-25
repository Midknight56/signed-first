import Foundation
import HybridKit
import SignedLogic

/// Launch flags for screen runs. `-screen <id>` opens a screen, `-seed` (debug builds only) fills an empty install with
/// the ready workspace and two drafts, `-offline` shows "No signal", `-cloud` turns the cloud on, `-gate <state>` sets the
/// on device model state, `-reset` erases everything first, `-standing <features>` gives standing yeses.
enum Launch {
  static func value(_ flag: String) -> String? {
    let args = ProcessInfo.processInfo.arguments
    guard let i = args.firstIndex(of: flag), i + 1 < args.count else { return nil }
    return args[i + 1]
  }

  /// Debug builds only: a release build never opens a screen from a launch flag.
  static var screen: String? {
    #if DEBUG
    return value("-screen")
    #else
    return nil
    #endif
  }
  static func has(_ flag: String) -> Bool { ProcessInfo.processInfo.arguments.contains(flag) }

  /// `-pdfbusy` holds the Share the PDF button in its busy state so a screen run can look at it (debug builds only).
  static var pdfHeld: Bool {
    #if DEBUG
    return has("-pdfbusy")
    #else
    return false
    #endif
  }
}

#if DEBUG
import HybridKitTesting

extension AppModel {
  func applyLaunchFlags() {
    if Launch.has("-reset") { eraseLocal() }
    if let gate = Launch.value("-gate") {
      let state: DeviceAvailability = switch gate {
      case "off": .appleIntelligenceNotEnabled
      case "downloading": .modelNotReady
      case "ineligible": .deviceNotEligible
      default: .available
      }
      fake?.setAvailability(state)
      Task { await refreshGate() }
    }
    if Launch.has("-offline") { setOffline(true) }
    // `-standing scope_draft,clause_cards`: an adult with those standing yeses, for the Settings, Models off switches.
    if let list = Launch.value("-standing") {
      saveAdult(true)
      prefs.standingConsent = list.split(separator: ",").map(String.init)
      savePrefs()
    }
    if Launch.has("-cloud") {
      remote.set("cloud_enabled", "true")
      config.markFetched()
      cloudFetched = true
    }
    if Launch.has("-empty") {
      var f = SetupForm()
      f.businessName = "Tall Thistle Renovations"
      f.currency = .CAD
      f.tradeRatesCents = ["electrical": 9600, "carpentry": 7200]
      f.markupBp = 2000
      f.taxBp = 1500
      f.starter = false
      saveSetup(f)
      prefs.tourDone = true
      savePrefs()
    }
    if Launch.has("-seed") { seedForScreens() }
    replayJournal()
  }

  /// The ready workspace, the tour done, and two drafts on the job: change order 3 (priced, details not yet checked) and
  /// change order 4 (waiting on hours).
  func seedForScreens() {
    if business == nil { _ = loadReadyWorkspace() }
    guard let job = jobs.first, !orders(of: job).contains(where: { $0.status == .draft }) else { return }
    prefs.tourDone = true
    savePrefs()
    if let asks = (try? JSONSerialization.jsonObject(with: Data(contentsOf: sharedURL.appending(path: "fixtures/asks.json")))) as? [String: Any],
       let list = asks["asks"] as? [[String: Any]], let e1 = list.first(where: { $0["id"] as? String == "E1" }),
       let data = try? JSONSerialization.data(withJSONObject: e1["lines"] ?? []), let lines = try? JSONDecoder().decode([Line].self, from: data) {
      let ask = e1["ask"] as? String ?? ""
      if var draft = makeDraft(job: job, ask: ask) {
        draft.lines = lines.map { var l = $0; l.calc = nil; return l }
        draft.daysAdded = e1["days"] as? Int ?? 1
        draft.draftSource = .ON_DEVICE
        draft.note = NoteRecord(intro: "Two new pot lights go in the hall ceiling. The client supplies the fixtures.", introSource: .ON_DEVICE, model: nil, text: "")
        draft.secondReader = SecondReaderRecord(status: .agrees, forRevision: 0, dropped: 0, at: Dates.stamp())
        saveOrder(draft)
      }
    }
  }
}
#endif
