import Foundation
import OSLog
import FoundationModels
import HybridKit
import HybridKitFirebase
import SignedLogic

/// The kit's schema guard behind the logic package's small protocol, so the model answer checks use the same schema
/// files as the web and Android.
struct KitAnswerSchema: AnswerSchema {
  let guards: [String: SchemaGuard]

  func check(_ schema: String, _ value: Any) -> Bool {
    guard let g = guards[schema], let json = try? JSONValue(any: value) else { return false }
    return g.isValid(json)
  }

  func firstIssue(_ schema: String, _ value: Any) -> String? {
    guard let g = guards[schema], let json = try? JSONValue(any: value) else { return "the answer is not valid JSON" }
    guard let issue = g.validate(json).first else { return nil }
    let field = issue.path.trimmingCharacters(in: CharacterSet(charactersIn: "."))
    return field.isEmpty ? issue.message : "\(field) \(issue.message)"
  }
}

/// A draft in progress on the Price card (spec 3.8, states).
struct DraftRun: Equatable {
  enum Phase: Equatable {
    case running(onDevice: Bool)
    case nothingFound(canAskCloud: Bool)
    case failed
    case quota
    case noSignalNoModel
    case needsPreview
    case cloudOff
    /// A sign in or App Check fault after one token refresh (spec 3.0 "Cloud access could not be checked.").
    case noAccess
  }

  var phase: Phase
  var revision: Int
  var startedAt: Date
  /// The device ran past its time and the one retry is running: the card says it is trying once more.
  var retrying = false
  /// A 429 sent the draft to the next cloud model: the card says it is trying another one.
  var steppedDown = false
  var credentialWaitText: String?

  var busyText: String? {
    guard case .running(let onDevice) = phase else { return nil }
    if let credentialWaitText { return credentialWaitText }
    if steppedDown { return T("card.tryingAnother") }
    if retrying { return T("card.tryingAgain") }
    return onDevice ? T("card.draftingDevice") : T("card.draftingCloud")
  }
}

/// The cloud preview sheet: the exact request, before it goes up (spec 16 C2).
struct PreviewRequest: Identifiable, Equatable {
  enum Reason: Equatable { case noDeviceModel, deviceFailed, clause, summary, askCloud, reader }

  var id = UUID()
  var envelope: RequestEnvelope
  var reason: Reason
  var orderId: String?
  var jobId: String?
}

/// A request that waits for signal or for the cloud (spec 6.11). Kept on this device until the kit queue is wired to
/// Firestore by the lead.
struct QueuedRequest: Identifiable, Equatable, Codable {
  enum State: String, Codable { case review, signal, running, cloud, retry, done, removed, blocked, failed }

  var id = Ids.make()
  var feature: String
  var envelope: RequestEnvelope
  var orderId: String?
  var jobId: String?
  var state: State
  var createdAt: Date
  /// The person said Send on the sheet for this one job (a later send has no one there to ask).
  var approved = false
  var editedWords: String?
}

/// One attempt that went to a cloud model, kept for "What goes up" (the last 50).
struct SentRequest: Identifiable, Equatable {
  var id = UUID()
  var feature: String
  var at: Date
  var bytes: Int
  var model: String?
  var result: String
  var text: String
}

/// What a source chip sheet shows (spec 3.0): model, time taken, checks passed, items dropped.
/// R40: the stored side of an answer. An answer whose side the backend did not report is UNKNOWN, never IN_CLOUD
/// (web ai.ts sourceOf, Android Records.kt).
func sourceWord(_ source: AnswerSource, reported: Bool) -> String {
  !reported ? "UNKNOWN" : source == .onDevice ? "ON_DEVICE" : "IN_CLOUD"
}

struct ChipFacts: Equatable {
  var source: AnswerSource
  var reported = true
  var model: String?
  var milliseconds: Int
  var checksPassed: Bool
  var dropped: Int
}

enum Feature: String, CaseIterable {
  case clientLine = "client_line", scopeDraft = "scope_draft", clientSummary = "client_summary"
  case secondReader = "second_reader", clauseCards = "clause_cards", jobSummary = "job_summary"
}

/// Collects the lines the on device model hands to `price_line`. A lock instead of an actor, so the router's
/// synchronous check can read it.
nonisolated final class ToolRecorder: @unchecked Sendable {
  private let lock = NSLock()
  private var lines: [[String: Any]] = []
  private var keys = Set<String>()
  private var cancelled = false
  let askScrubbed: String

  init(askScrubbed: String) { self.askScrubbed = askScrubbed }

  var accepted: [[String: Any]] { lock.withLock { lines } }
  func cancel() { lock.withLock { cancelled = true } }

  /// One sentence made by code, with no money and no hours, so nothing private can reach a model (spec 5.2).
  func accept(_ line: [String: Any]) -> String {
    lock.withLock {
      if cancelled { return "Not saved." }
      let source = (line["source"] as? String) ?? ""
      let work = (line["work"] as? String) ?? ""
      if Scrub.normQuote(source).unicodeScalars.count < 3 || !Scrub.quotePasses(askScrubbed, source) { return "Not saved. The source was not found in the note." }
      let key = "\(Scrub.normQuote(source))|\(Scrub.normQuote(work))"
      if !keys.insert(key).inserted { return "Already saved." }
      if lines.count >= Checks.maxLinesKept { return "Not saved. The note has too many lines." }
      lines.append(line)
      let n = lines.count
      return (line["hours"] as? Double) == nil ? "Line \(n) saved. The app will price it." : "Line \(n) saved. It needs hours from the contractor."
    }
  }

  func json() -> String {
    let obj: [String: Any] = ["lines": accepted]
    return (try? String(decoding: JSONSerialization.data(withJSONObject: obj), as: UTF8.self)) ?? "{\"lines\":[]}"
  }
}

/// `price_line` (spec 5.2): the iPhone's on device model calls it once for each piece of work, and code prices it.
struct PriceLineTool: FoundationModels.Tool {
  let name = "price_line"
  let description = "Saves one piece of work from the contractor's note so the app can price it. Call it once for each piece of work in the note."
  let recorder: ToolRecorder
  let counter: ToolCallCounter?

  @Generable
  struct Arguments {
    @Guide(description: "The work in a few plain words") var work: String
    @Guide(description: "Copied word for word from the note") var source: String
    @Guide(description: "The trade", .anyOf(["carpentry", "electrical", "plumbing", "drywall", "flooring", "demolition", "hvac", "exterior"]))
    var trade: String
    @Guide(description: "How many units of work. Use 1 when the note gives no work count.") var qty: Double
    @Guide(description: "The unit", .anyOf(["each", "m", "m2", "hour", "lot"])) var unit: String
    @Guide(description: "Hours, only when the note states hours for this work") var hours: Double?
    @Guide(description: "Added days, only when the note states them") var days: Int?
    @Guide(description: "True only when the note removes or cancels this work") var credit: Bool
    @Guide(description: "Materials the note names for this work") var materials: [MaterialArg]
  }

  @Generable
  struct MaterialArg {
    var name: String
    @Guide(description: "Use 0 for a client supplied part unless the note states a number beside that part. Contractor supplied parts keep their count. Use 1 when no contractor count is given.")
    var qty: Double
    var unit: String
    @Guide(description: "True when the note says the client supplies it") var clientSupplies: Bool
  }

  func call(arguments a: Arguments) async throws -> String {
    counter?.increment()
    var line: [String: Any] = ["work": a.work, "source": a.source, "trade": a.trade, "qty": a.qty, "unit": a.unit, "credit": a.credit,
                               "materials": a.materials.map { ["name": $0.name, "qty": $0.qty, "unit": $0.unit, "clientSupplies": $0.clientSupplies] as [String: Any] }]
    if let h = a.hours { line["hours"] = h }
    return recorder.accept(line)
  }
}

/// The six calls of spec 5 on the kit's router. One `FeatureSpec` for each, one mode for each.
@MainActor
final class AIService {
  let app: AppModel
  let router: HybridRouter
  let checks: Checks
  let ledger: Ledger
  let whatGoes: WhatGoesUp
  let toolCounter = ToolCallCounter()
  /// The on device draft calls `price_line` (spec 5.2): Apple's model fills the tool's typed arguments instead of writing
  /// JSON. Only a scripted run (debug build with the fake) starts with it off.
  var useTools: Bool
  private var tasks: [String: Task<Void, Never>] = [:]
  private var recorders: [String: ToolRecorder] = [:]
  // The router reports the feature. This keeps its status on the order that made the call.
  @TaskLocal private static var draftOrderID: String?

  init(app: AppModel, credentialClock: any HybridKit.Clock = SystemClock()) {
    self.app = app
    #if DEBUG
    useTools = app.fake == nil
    #else
    useTools = true
    #endif
    ledger = Ledger(store: app.ledgerStore)
    whatGoes = WhatGoesUp(store: UserDefaultsStore(app.defaults, prefix: "signedfirst.wgu."))
    checks = Checks(schema: KitAnswerSchema(guards: app.guards), rules: app.rules, plainModelText: plainAnswer)
    router = HybridRouter(backend: app.backend, gate: app.gate, signal: app.signal, cloudSwitch: app.config, ledger: ledger, toolCounter: toolCounter,
                          onStepDown: { [weak app] feature, _, _ in await app?.ai.steppedDown(feature) },
                          credentialClock: credentialClock,
                          onCredentialWait: { [weak app] feature in await app?.ai.credentialWait(feature) })
  }

  /// A 429 sent a draft to the next cloud model (kit onStepDown): each running draft says "Trying another cloud model."
  func steppedDown(_ feature: String) {
    guard feature == Feature.scopeDraft.rawValue else { return }
    for (id, run) in app.draftRuns { if case .running = run.phase { app.draftRuns[id]?.steppedDown = true } }
  }

  private func credentialWait(_ feature: String) {
    guard feature == Feature.scopeDraft.rawValue, !Task.isCancelled, let id = Self.draftOrderID,
          case .running = app.draftRuns[id]?.phase else { return }
    let uid = app.backend is FirebaseBackend ? FirebaseBase.uid : app.accountUid
    app.draftRuns[id]?.credentialWaitText = uid == nil ? T("cloud.waitingForSignIn") : T("cloud.waitingForCloud")
  }

  // MARK: Feature specs (spec 5, table)

  func spec(_ f: Feature, mode: InferenceMode? = nil, excluding: String? = nil, instructions: String? = nil) -> FeatureSpec {
    var models = app.config.modelList("cloud_model_list")
    switch f {
    case .secondReader:
      // Only its own list (web world.ts modelListKey): a reader 429 never falls to the draft models.
      models = app.config.modelList("second_reader_model").filter { $0 != excluding }
    default: break
    }
    let defaultMode: InferenceMode
    var allowed: Set<InferenceMode>
    switch f {
    case .clientLine, .clientSummary: defaultMode = .onlyOnDevice; allowed = [.onlyOnDevice]
    case .scopeDraft: defaultMode = .preferOnDevice; allowed = [.preferOnDevice, .onlyOnDevice, .onlyInCloud]
    case .secondReader: defaultMode = .onlyInCloud; allowed = [.onlyInCloud]
    case .clauseCards, .jobSummary: defaultMode = .preferInCloud; allowed = [.preferInCloud, .onlyOnDevice, .onlyInCloud]
    }
    // A device draft past 45 s is a runaway (lead pick 18 Nov, web world.ts deviceTimeoutMs): one retry, then it fails.
    let deviceTime: Duration = f == .scopeDraft ? draftDeviceTime : .seconds(90)
    return FeatureSpec(id: f.rawValue, mode: mode ?? defaultMode, allowedModes: allowed, cloudModels: models, instructions: instructions,
                       deviceTimeout: deviceTime, answerSchema: CloudSchema.schema(f, shared: app.sharedURL))
  }

  /// A device draft's time (45 s, lead pick 18 Nov). Tests shorten it to see the clock cut a slow answer off.
  var draftDeviceTime: Duration = .seconds(45)
  /// The rule put first on the one retry of a device draft that ran past its time (web ai.ts runOnceMore).
  static let shortRule = "keep the answer short, at most 6 lines"

  var deviceReady: Bool { app.gate.isReady }

  /// A standing yes counts only after a Yes to 18 or older; a yes from before the question does not skip it.
  func hasStandingConsent(_ f: Feature) -> Bool { app.prefs.adultConfirmed == true && app.prefs.standingConsent.contains(f.rawValue) }

  /// The standing yeses, in the spec's order, for the off switches in Settings, Models (spec line 3803).
  func standingYeses() -> [Feature] { [Feature.scopeDraft, .secondReader, .clauseCards, .jobSummary].filter(hasStandingConsent) }

  /// Settings, Models: the off switch. It only takes a yes back; a yes is given on the sheet, where the words show.
  /// Queued work that relied on it then asks again (the queue reads the yes at each run).
  func takeBackConsent(_ f: Feature) {
    app.prefs.standingConsent.removeAll { $0 == f.rawValue }
    app.savePrefs()
  }

  // MARK: Sent log

  private func logSent(_ f: Feature, text: String, answer: AnswerSource?, model: String?, failure: FailureKind?) {
    guard answer == .inCloud || (answer == nil && failure != nil && failure!.isCloudSide) else { return }
    let result = answer == .inCloud ? "Answered" : (failure == .rateLimited ? "Limit used up" : "Failed")
    app.sent.append(SentRequest(feature: f.rawValue, at: Date(), bytes: text.utf8.count, model: model, result: result, text: text))
    if app.sent.count > WhatGoesUp.logLimit { app.sent.removeFirst(app.sent.count - WhatGoesUp.logLimit) }
    let p = CloudPayload(feature: f.rawValue, text: text)
    Task { await whatGoes.didSend(p) }
  }

  // MARK: A0 client_line

  func splitClientLine(_ line: String) async -> Checks.ClientResult? {
    let span = app.begin("client_line")
    guard deviceReady else {
      span.end("failed", ["kept": AppModel.count(0), "dropped": AppModel.count(0)])
      return nil
    }
    let built = app.prompts.build(.client_line, PromptFacts(line: line))
    #if DEBUG
    Demo.script(app, .clientLine, ask: line)
    #endif
    let outcome = await router.run(spec(.clientLine), prompt: built.text, check: { [checks] text in
      checks.clientFields(text, line: line).failed ? .fail(rule: "Answer with only JSON.") : .pass
    })
    guard let a = outcome.answer else {
      span.end("failed", ["kept": AppModel.count(0), "dropped": AppModel.count(0)])
      return nil
    }
    let r = checks.clientFields(a.value, line: line)
    span.end("success", ["kept": AppModel.count([r.fields.name, r.fields.siteAddress, r.fields.phone, r.fields.email].filter { !$0.isEmpty }.count), "dropped": AppModel.count(r.dropped)])
    return r
  }

  // MARK: A1 scope_draft

  func tradesWithRate(_ o: OrderRecord) -> [Trade] {
    Trade.allCases.filter { (o.rates.tradeRates[$0.rawValue] ?? 0) > 0 }
  }

  func scopeEnvelope(_ o: OrderRecord, ask: String? = nil) -> RequestEnvelope? {
    let facts = PromptFacts(ask: ask ?? o.askScrubbed ?? o.ask, trades: tradesWithRate(o).map(\.rawValue))
    return try? app.prompts.envelope(app.prompts.build(.scope_draft, facts), models: spec(.scopeDraft).cloudModels, targetRevision: o.draftRevision)
  }

  /// "Draft the extra" (spec 3.7). `cloudOnce` is the one send the person approved on the preview sheet.
  func draft(orderId: String, cloudOnce: Bool = false, editedAsk: String? = nil, appendQuote: String? = nil) {
    guard let o0 = app.order(orderId), let job = app.job(o0.jobId) else { return }
    var o = o0
    if let edited = editedAsk {
      o.askScrubbed = String(edited.prefix(700))
      o.draftRevision += 1
      app.saveOrderRaw(o)
    }
    let revision = o.draftRevision
    // The one cloud send needs a Yes to 18 or older; the preview sheet comes after it.
    if cloudOnce && app.prefs.adultConfirmed != true { return }
    tasks[orderId]?.cancel()
    let standing = hasStandingConsent(.scopeDraft)
    let online = app.online
    let cloudAvailable = app.cloudOn

    // With no standing consent nothing may fall back to the cloud unseen (spec 3.7): device only when it is ready.
    if !cloudOnce && !deviceReady {
      if app.prefs.adultConfirmed == false {
        app.draftRuns[orderId] = DraftRun(phase: .cloudOff, revision: revision, startedAt: Date())
        return
      }
      if !online || !cloudAvailable || app.cloudQuotaSpent {
        let phase: DraftRun.Phase = !online ? .noSignalNoModel : !cloudAvailable ? .cloudOff : .quota
        app.draftRuns[orderId] = DraftRun(phase: phase, revision: revision, startedAt: Date())
        return
      }
      if !standing {
        // The 18 or older question comes before the preview sheet (spec B 3.18).
        if app.prefs.adultConfirmed == nil {
          Task { [weak self] in
            _ = await self?.app.adult()
            self?.draft(orderId: orderId)
          }
          return
        }
        app.draftRuns[orderId] = DraftRun(phase: .needsPreview, revision: revision, startedAt: Date())
        return
      }
    }
    let mode: InferenceMode = cloudOnce ? .onlyInCloud : (deviceReady ? (standing ? .preferOnDevice : .onlyOnDevice) : .preferOnDevice)
    let willBeDevice = mode == .onlyOnDevice || (mode == .preferOnDevice && deviceReady)
    app.draftRuns[orderId] = DraftRun(phase: .running(onDevice: willBeDevice), revision: revision, startedAt: Date())

    tasks[orderId] = Task { [weak self] in
      await self?.runDraft(o, job: job, mode: mode, revision: revision, appendQuote: appendQuote)
    }
  }

  func cancelDraft(_ orderId: String) {
    tasks[orderId]?.cancel()
    tasks[orderId] = nil
    recorders[orderId]?.cancel()
    app.draftRuns[orderId] = nil
  }

  private func runDraft(_ o: OrderRecord, job: JobRecord, mode: InferenceMode, revision: Int, appendQuote: String? = nil) async {
    let span = app.begin("draft")
    let began = Date()
    func end(_ outcome: String, _ reason: String, source: String? = nil, lines: Int = 0, dropped: Int = 0, tools: Int = 0) {
      var p: [String: TelemetryValue] = ["lines": AppModel.count(lines), "dropped": AppModel.count(dropped), "tool_calls": AppModel.count(tools),
                                         "ms_bucket": AppModel.msBucket(since: began), "reason": .word(reason)]
      if let source { p["source"] = .word(source) }
      span.end(outcome, p)
    }
    let ask = appendQuote.map { app.scrubbed($0, job: job) } ?? o.askScrubbed ?? o.ask
    let trades = tradesWithRate(o)
    let ctx = Checks.ScopeContext(askScrubbed: ask, tradesWithRate: trades, book: app.bookItems, currency: job.currency)
    let facts = PromptFacts(ask: ask, trades: trades.map(\.rawValue))
    let useToolPath = useTools && mode == .onlyOnDevice
    let built = app.prompts.build(useToolPath ? .scope_draft_tools : .scope_draft, facts)
    let f = spec(.scopeDraft, mode: mode, instructions: useToolPath ? built.instructions : nil)
    let recorder = ToolRecorder(askScrubbed: ask)
    recorders[o.id] = recorder
    #if DEBUG
    Demo.script(app, .scopeDraft, ask: ask, plan: router.plan(f), tool: useToolPath)
    #endif
    let tools: [any FoundationModels.Tool] = useToolPath ? [PriceLineTool(recorder: recorder, counter: toolCounter)] : []
    let checks = self.checks
    let check: @Sendable (String) -> CheckResult = { text in
      if useToolPath {
        if recorder.accepted.isEmpty { return .fail(rule: "Call price_line once for each piece of work.") }
        return checks.scopeDraft(recorder.json(), ctx, allowsUncountedClientMaterials: true).rule.map { .fail(rule: $0) } ?? .pass
      }
      let r = checks.scopeDraft(text, ctx)
      return r.failed ? .fail(rule: r.rule ?? "Answer with only JSON that has a lines list.") : .pass
    }
    var outcome = await Self.$draftOrderID.withValue(o.id) {
      await router.run(f, prompt: built.text, tools: tools, check: check)
    }
    if case .failed(.timeout, _) = outcome, !cloudCall(f), !Task.isCancelled, app.order(o.id)?.draftRevision == revision {
      // The device ran past its time: once more on the device, with the short answer rule first.
      app.draftRuns[o.id] = DraftRun(phase: .running(onDevice: true), revision: revision, startedAt: Date(), retrying: true)
      let again = spec(.scopeDraft, mode: .onlyOnDevice, instructions: useToolPath ? built.instructions : nil)
      outcome = await router.run(again, prompt: HybridRouter.retryLine(Self.shortRule) + "\n\n" + built.text, tools: tools, check: check)
    }
    if Task.isCancelled { end("cancelled", "cancelled"); return }
    guard var current = app.order(o.id), current.draftRevision == revision, current.status == .draft else {
      app.draftRuns[o.id] = nil // a late answer after a hand edit is dropped (spec 3.8)
      end("cancelled", "stale")
      return
    }
    switch outcome {
    case .failed(let kind, _):
      end("failed", kind == .rateLimited ? "quota" : kind == .timeout ? "timeout" : kind == .badOutput ? "schema" : "error")
      if cloudCall(f) { logSent(.scopeDraft, text: built.text, answer: nil, model: nil, failure: kind) }
      if kind == .rateLimited {
        app.cloudQuotaSpent = true
        app.draftRuns[o.id] = DraftRun(phase: .quota, revision: revision, startedAt: Date())
      } else if kind == .appCheck || kind == .unauthenticated {
        // The router has already refreshed the token once (web ai.ts cloudAccess "failed").
        app.draftRuns[o.id] = DraftRun(phase: .noAccess, revision: revision, startedAt: Date())
      } else if kind == .cloudOff {
        app.draftRuns[o.id] = DraftRun(phase: .cloudOff, revision: revision, startedAt: Date())
      } else if mode == .onlyOnDevice, app.cloudOn, current.lines.isEmpty, !hasStandingConsent(.scopeDraft) {
        // A device draft that failed is followed, with consent, by a cloud request (spec 5.2).
        app.draftRuns[o.id] = DraftRun(phase: .needsPreview, revision: revision, startedAt: Date())
      } else {
        app.draftRuns[o.id] = DraftRun(phase: .failed, revision: revision, startedAt: Date())
      }
    case .answer(let a):
      if a.source == .inCloud { logSent(.scopeDraft, text: built.text, answer: .inCloud, model: a.modelName, failure: nil) }
      let raw = useToolPath ? recorder.json() : a.value
      // Plain words once, on arrival (web checks.ts plain()): stored, shown, signed and printed text are the same.
      let result = Self.plain(checks.scopeDraft(raw, ctx, allowsUncountedClientMaterials: useToolPath))
      current.droppedLines = result.droppedLines.isEmpty ? nil : Array(result.droppedLines.prefix(6))
      current.draftSource = DraftSource(rawValue: sourceWord(a.source, reported: a.sourceReported))
      current.draftModel = a.modelName.map { String($0.prefix(60)) }
      app.lastChip[current.id] = ChipFacts(source: a.source, reported: a.sourceReported, model: a.modelName, milliseconds: a.milliseconds, checksPassed: !result.failed, dropped: result.dropped)
      let source = sourceWord(a.source, reported: a.sourceReported)
      let toolCalls = useToolPath ? recorder.accepted.count : 0
      if result.lines.isEmpty {
        end("failed", "empty", source: source, dropped: result.dropped, tools: toolCalls)
        app.saveOrderRaw(current)
        app.draftRuns[o.id] = DraftRun(phase: .nothingFound(canAskCloud: a.source == .onDevice && app.cloudOn), revision: revision, startedAt: Date())
        return
      }
      current.leftOut = result.leftOut.isEmpty ? nil : Array(result.leftOut.prefix(6))
      if appendQuote != nil {
        // "Also asked: Add it" (spec 3.8): the lines for the quote are added to the ones already there.
        var next = current.lines
        for var l in result.lines where next.count < 12 {
          l.id = "l\((next.compactMap { Int($0.id.dropFirst()) }.max() ?? 0) + 1)"
          next.append(l)
        }
        current.lines = next
        current.daysAdded = min(Checks.maxDays, current.daysAdded + result.daysAdded)
        current.secondReader?.status = .seen
      } else {
        current.lines = result.lines
        current.daysAdded = result.daysAdded
      }
      if app.saveOrder(current) {
        app.draftRuns[o.id] = nil
        end("success", "none", source: source, lines: result.lines.count, dropped: result.dropped, tools: toolCalls)
      } else {
        app.draftRuns[o.id] = DraftRun(phase: .failed, revision: revision, startedAt: Date())
        end("failed", "error", source: source, lines: result.lines.count, dropped: result.dropped, tools: toolCalls)
      }
      if let saved = app.order(o.id) {
        scheduleIntro(saved)
        queueSecondReader(saved)
      }
    }
  }

  /// The model's scope words without Markdown marks. Source words are quotes of the note and stay exact.
  static func plain(_ r: Checks.ScopeResult) -> Checks.ScopeResult {
    var r = r
    r.lines = r.lines.map { l in
      var l = l
      l.work = plainAnswer(l.work)
      l.materials = l.materials.map { var m = $0; m.name = plainAnswer(m.name); return m }
      return l
    }
    r.droppedLines = r.droppedLines.map(plainAnswer)
    r.leftOut = r.leftOut.map { var x = $0; x.work = plainAnswer(x.work); return x }
    return r
  }

  private func cloudCall(_ f: FeatureSpec) -> Bool {
    if case .success(let route) = router.plan(f) { return !route.startsOnDevice }
    return false
  }

  // MARK: A2 client_summary (the introduction)

  private var introRuns: [String: String] = [:]

  /// Writes the introduction on the device when the card first has a line and after the work list changes. Identical
  /// input is not sent twice. With no device model, or on any failure, code writes it (spec 5.3).
  func scheduleIntro(_ order: OrderRecord, force: Bool = false) {
    guard deviceReady, let o = app.order(order.id), o.status == .draft, let job = app.job(o.jobId),
          !o.lines.isEmpty, o.note?.introSource != .TYPED else { return }
    let works = o.lines.map { app.scrubbed(Fmt.workWithUncountedMaterials($0), job: job) }
    let workLabels = o.lines.map { app.scrubbed($0.work, job: job) }
    let key = works.joined(separator: "\n")
    if !force, introRuns[o.id] == key { return }
    introRuns[o.id] = key
    let built = app.prompts.build(.client_summary, PromptFacts(works: works))
    #if DEBUG
    Demo.script(app, .clientSummary, ask: key)
    #endif
    let span = app.begin("note")
    Task { [weak self] in
      guard let self else { return }
      // Check the single reply before writing its result to the app's ledger.
      let singleReply = HybridRouter(backend: self.app.backend, gate: self.app.gate, signal: self.app.signal, cloudSwitch: self.app.config)
      let outcome = await singleReply.run(self.spec(.clientSummary), prompt: built.text)
      let checked = outcome.answer.map { self.checks.intro($0.value, works: workLabels) }
      if var entry = await singleReply.ledger.store.entries().first {
        if checked?.ok == false {
          entry.ok = false
          entry.source = nil
          entry.failure = .badOutput
        }
        await self.ledger.record(entry)
      }
      guard var current = self.app.order(o.id), current.status == .draft,
            current.draftRevision == o.draftRevision, current.note == o.note else { span.end("cancelled"); return }
      let previous = current.note
      if let a = outcome.answer, let checked, checked.ok {
        current.note = NoteRecord(intro: checked.text, introSource: .ON_DEVICE, model: nil, text: "")
        self.app.lastChip[current.id + ".intro"] = ChipFacts(source: .onDevice, model: nil, milliseconds: a.milliseconds, checksPassed: true, dropped: 0)
        span.end("success", ["source": .word("ON_DEVICE")])
      } else {
        current.note = NoteRecord(intro: Signing.codeIntro, introSource: .APP, model: nil, text: "")
        self.app.lastChip[current.id + ".intro"] = nil
        span.end("failed", ["source": .word("APP")])
      }
      // A changed iPhone note goes up with the next draft revision, as required for a full draft write.
      if current.note?.intro != previous?.intro || current.note?.introSource != previous?.introSource {
        self.app.saveOrder(current)
      }
      if current.note?.introSource == .APP {
        await self.ledger.record(LedgerEntry(feature: Feature.clientSummary.rawValue, source: .byApp, ok: true, at: Date()))
      }
    }
  }

  // MARK: A3 second_reader

  func queueSecondReader(_ o: OrderRecord) {
    guard var current = app.order(o.id), current.status == .draft || current.status == .signed else { return }
    let revision = current.draftRevision
    // With no standing yes the reader stays off; only a tap on its chip asks (spec B 3.11, 16 C2).
    if app.prefs.useCloud == false || !hasStandingConsent(.secondReader) {
      current.secondReader = SecondReaderRecord(status: .off, forRevision: revision)
      app.saveOrderRaw(current)
      return
    }
    // I16: a draft for this order that is queued or running replaces these lines, and its answer starts the reader.
    // Reading the old lines now would be a wasted cloud call, so the reader stays off until then.
    if draftStillToRun(current.id) {
      current.secondReader = SecondReaderRecord(status: .off, forRevision: revision)
      app.saveOrderRaw(current)
      return
    }
    guard app.online, app.cloudOn else {
      current.secondReader = SecondReaderRecord(status: .waiting, forRevision: revision)
      app.saveOrderRaw(current)
      app.log("second_reader_queued")
      // I13: the waiting reader shows in What goes up as one job, so Remove can turn it off.
      let live = app.queued.contains { $0.feature == Feature.secondReader.rawValue && $0.orderId == current.id && $0.state != .removed && $0.state != .done }
      if !live, let env = readerEnvelope(current) {
        enqueue(feature: .secondReader, envelope: env, orderId: current.id, jobId: current.jobId, state: .signal)
      }
      return
    }
    runSecondReader(current, revision: revision)
  }

  /// A draft for this order is running, or waits in the queue (web runQueued, Android sendReader).
  func draftStillToRun(_ orderId: String) -> Bool {
    if case .running = app.draftRuns[orderId]?.phase { return true }
    return app.queued.contains { $0.orderId == orderId && $0.feature == Feature.scopeDraft.rawValue && $0.state != .done && $0.state != .removed }
  }

  /// Each line's work as the second reader sends it: scrubbed, as web scrubFor and Android scrubbed do.
  func readerRows(_ o: OrderRecord, job: JobRecord?) -> [(work: String, source: String)] {
    o.lines.map { line in
      (work: job.map { app.scrubbed(line.work, job: $0) } ?? Scrub.scrub(line.work, ScrubContext()), source: line.source)
    }
  }

  private func readerPrompt(_ o: OrderRecord, job: JobRecord?) -> BuiltPrompt {
    let facts = PromptFacts(ask: o.askScrubbed ?? o.ask, lineRows: readerRows(o, job: job))
    var prompt = app.prompts.build(.second_reader, facts)
    if o.hasBlankQuantity { prompt.input += Signing.notReadySentence + "\n" }
    return prompt
  }

  /// The words the second reader sends, for the preview sheet a chip tap opens.
  func readerEnvelope(_ o: OrderRecord) -> RequestEnvelope? {
    try? app.prompts.envelope(readerPrompt(o, job: app.job(o.jobId)), models: spec(.secondReader).cloudModels, targetRevision: o.draftRevision)
  }

  /// Send on the reader's preview sheet: this one read, after a Yes to 18 or older.
  func readOnce(_ orderId: String) {
    guard app.prefs.adultConfirmed == true, app.online, app.cloudOn, let o = app.order(orderId) else { return }
    runSecondReader(o, revision: o.draftRevision)
  }

  func runSecondReader(_ o: OrderRecord, revision: Int) {
    guard let job = app.job(o.jobId) else { return }
    let ask = o.askScrubbed ?? o.ask
    let built = readerPrompt(o, job: job)
    let f = spec(.secondReader, excluding: o.draftSource == .IN_CLOUD ? o.draftModel : nil)
    #if DEBUG
    Demo.script(app, .secondReader, ask: ask, plan: router.plan(f))
    #endif
    app.readerRuns.insert(o.id)
    let span = app.begin("second_reader")
    Task { [weak self] in
      guard let self else { return }
      let ctx = Checks.ReaderContext(askScrubbed: ask, lines: o.lines.map { ($0.source, $0.taskItemId) }, book: self.app.bookItems, currency: job.currency)
      let checks = self.checks
      let began = Date()
      let outcome = await self.router.run(f, prompt: built.text, check: { text in
        let r = checks.secondReader(text, ctx)
        return r.failed ? .fail(rule: r.rule ?? "Answer with only JSON that has a missed list.") : .pass
      })
      #if DEBUG
      if case let .failed(kind, detail) = outcome {
        Logger(subsystem: "com.midknightltd.signedfirst", category: "model")
          .info("second reader failed after \(Int(Date().timeIntervalSince(began) * 1000)) ms: \(String(describing: kind)) \(String(detail.prefix(400)))")
      }
      #endif
      self.app.readerRuns.remove(o.id)
      guard var current = self.app.order(o.id), current.draftRevision == revision else {
        span.end("cancelled", ["missed": AppModel.count(0), "dropped": AppModel.count(0), "model_index": AppModel.count(0), "reason": .word("stale")])
        return
      }
      let now = Dates.stamp()
      switch outcome {
      case .answer(let a):
        let r = checks.secondReader(a.value, ctx)
        self.logSent(.secondReader, text: built.text, answer: .inCloud, model: a.modelName, failure: nil)
        current.secondReader = SecondReaderRecord(status: r.failed ? .failed : (r.status == .agrees ? .agrees : (r.missed.isEmpty ? .failed : .missed)),
                                                  forRevision: revision, missed: r.missed.map { MissedRecord(item: String($0.item.prefix(80)), quote: String($0.quote.prefix(200))) },
                                                  dropped: min(20, r.dropped), model: a.modelName.map { String($0.prefix(60)) }, at: now)
        self.app.lastChip[current.id + ".reader"] = ChipFacts(source: .inCloud, model: a.modelName, milliseconds: a.milliseconds, checksPassed: !r.failed, dropped: r.dropped)
        span.end(r.failed ? "failed" : "success", ["missed": AppModel.count(r.missed.count), "dropped": AppModel.count(r.dropped),
                                                    "model_index": AppModel.count(a.modelName.flatMap { f.cloudModels.firstIndex(of: $0) } ?? 0),
                                                    "reason": .word(r.failed ? "schema" : "none")])
      case .failed(let kind, _):
        self.logSent(.secondReader, text: built.text, answer: nil, model: nil, failure: kind)
        if kind == .rateLimited { self.app.readerQuotaSpent = true }
        span.end("failed", ["missed": AppModel.count(0), "dropped": AppModel.count(0), "model_index": AppModel.count(0),
                            "reason": .word(kind == .rateLimited ? "quota" : kind == .badOutput ? "schema" : "error")])
        current.secondReader = SecondReaderRecord(status: kind == .badOutput ? .failed : .unavailable, forRevision: revision, at: now)
      }
      self.app.saveOrderRaw(current)
    }
  }

  // MARK: A4 clause_cards and A5 job_summary

  func clauseEnvelope(text: String, job: JobRecord? = nil) -> RequestEnvelope? {
    let facts = PromptFacts(clause: app.scrubbed(text, job: job ?? JobRecord(jobKey: "", currency: .CAD, name: "", createdAt: "", updatedAt: "")))
    return try? app.prompts.envelope(app.prompts.build(.clause_cards, facts), models: spec(.clauseCards).cloudModels, targetRevision: app.clause?.draftRevision ?? 0)
  }

  /// "Read my clause". `deviceOnly` is the "Use this device" button on the preview sheet.
  /// `queued` is a job from the queue: its prompt is the one the person saw, and its one send was approved then.
  func readClause(text: String, deviceOnly: Bool, queued: RequestEnvelope? = nil, then done: @escaping @MainActor (Bool) -> Void) {
    let scrubbedText = app.scrubbed(text, job: JobRecord(jobKey: "", currency: .CAD, name: "", createdAt: "", updatedAt: ""))
    var built = app.prompts.build(.clause_cards, PromptFacts(clause: scrubbedText))
    if let queued {
      built.instructions = queued.instructions
      built.input = queued.input
    }
    let mode: InferenceMode = deviceOnly ? .onlyOnDevice : (queued != nil ? .onlyInCloud : .preferInCloud)
    let f = spec(.clauseCards, mode: mode)
    #if DEBUG
    Demo.script(app, .clauseCards, ask: text, plan: router.plan(f))
    #endif
    var c = app.clause ?? ClauseRecord(text: text, cards: [], updatedAt: Dates.stamp())
    c.text = text
    c.draftRevision += 1
    let revision = c.draftRevision
    let span = app.begin("clause")
    Task { [weak self] in
      guard let self else { return }
      let checks = self.checks
      let outcome = await self.router.run(f, prompt: built.text, check: { answer in
        let r = checks.clauseCards(answer, clause: text)
        return r.failed ? .fail(rule: r.rule ?? "Answer with only JSON that has a cards list.") : .pass
      })
      switch outcome {
      case .answer(let a):
        let r = checks.clauseCards(a.value, clause: text)
        if a.source == .inCloud { self.logSent(.clauseCards, text: built.text, answer: .inCloud, model: a.modelName, failure: nil) }
        c.cards = r.cards
        c.dropped = min(50, r.dropped)
        c.removed = 0
        c.status = .read
        c.source = SourceTag(rawValue: sourceWord(a.source, reported: a.sourceReported))
        c.model = a.modelName.map { String($0.prefix(60)) }
        c.readAt = Dates.stamp()
        c.reviewedRevision = -1
        span.end("success", ["source": .word(sourceWord(a.source, reported: a.sourceReported)), "cards": AppModel.count(r.cards.count), "dropped": AppModel.count(r.dropped)])
        guard self.app.clause?.draftRevision ?? 0 < revision else { return }
        self.app.saveClause(c)
        done(true)
      case .failed(let kind, _):
        if kind == .rateLimited { self.app.cloudQuotaSpent = true }
        span.end("failed", ["cards": AppModel.count(0), "dropped": AppModel.count(0)])
        if kind == .offline || kind == .deviceMissing || kind == .cloudOff {
          c.status = .waiting
          self.app.saveClause(c)
        } else {
          c.status = .failed
          self.app.saveClause(c)
        }
        done(false)
      }
    }
  }

  /// "Job summary" (spec 3.6): the cloud first when it is on, else the device, else code.
  /// The job summary (spec A4), as web ai.ts jobSummaryRun: with the cloud blocked or a No to 18 or older it runs on the
  /// device or code writes it; with no standing yes the What goes up sheet comes first (Send, the device, by hand, cancel).
  func writeJobSummary(_ job: JobRecord) async {
    let signed = app.orders(of: job).filter { $0.status == .signed }.sorted { $0.number < $1.number }
    guard !signed.isEmpty else {
      saveSummary(job, orders: [], intro: Checks.codeSummaryIntro, source: .APP, model: nil)
      return
    }
    let signedWorks = signed.flatMap { $0.lines.map(\.work) }
    let orders = signed.map { order in
      let works = order.lines.map(Fmt.workWithUncountedMaterials).joined(separator: ", ")
      return Checks.SummaryOrder(label: order.displayLabel, works: String(works.prefix(Prompts.jobSummaryWorksChars)),
                                 totalCents: order.totals.totalCents, days: order.daysAdded)
    }
    let span = app.begin("job_summary")
    var works = signed.map {
      let labels = $0.lines.map(\.work).joined(separator: ", ")
      return app.scrubbed(String(labels.prefix(Prompts.jobSummaryWorksChars)), job: job)
    }
    let device = deviceReady
    var mode: InferenceMode = .preferInCloud
    if !app.cloudOn || !app.prefs.useCloud {
      mode = .onlyOnDevice
    } else if !(await app.adult()) {
      mode = .onlyOnDevice
    } else if !hasStandingConsent(.jobSummary) {
      let built = app.prompts.build(.job_summary, PromptFacts(works: works))
      guard let env = try? app.prompts.envelope(built, models: spec(.jobSummary).cloudModels, targetRevision: job.draftRevision) else { return }
      let decision = await app.askPreview(feature: .jobSummary, envelope: env, words: works.joined(separator: "\n"))
      switch decision {
      case .cancel: return span.end("cancelled")
      case .hand:
        span.end("success", ["source": .word("APP")])
        return saveSummary(job, orders: orders, intro: Checks.codeSummaryIntro, source: .APP, model: nil)
      case .device: mode = .onlyOnDevice
      case let .send(edited, always):
        if always, !app.prefs.standingConsent.contains(Feature.jobSummary.rawValue) {
          app.prefs.standingConsent.append(Feature.jobSummary.rawValue)
          app.savePrefs()
        }
        if let edited { works = edited.split(separator: "\n").map { app.scrubbed(String($0), job: job) } }
      }
    }
    if mode == .onlyOnDevice && !device {
      span.end("success", ["source": .word("APP")])
      return saveSummary(job, orders: orders, intro: Checks.codeSummaryIntro, source: .APP, model: nil)
    }
    let built = app.prompts.build(.job_summary, PromptFacts(works: works))
    let f = spec(.jobSummary, mode: mode)
    #if DEBUG
    Demo.script(app, .jobSummary, ask: works.joined(separator: "\n"), plan: router.plan(f))
    #endif
    let allSigned = app.orders(of: job).allSatisfy { $0.status == .signed }
    let outcome = await router.run(f, prompt: built.text, check: {
      self.checks.summaryIntro($0, allSigned: allSigned, signedWorks: signedWorks).ok
        ? .pass : .fail(rule: "No numbers, prices, dates, hours or days.")
    })
    if let answer = outcome.answer {
      if answer.source == .inCloud {
        logSent(.jobSummary, text: built.text, answer: .inCloud, model: answer.modelName, failure: nil)
      }
      let checked = checks.summaryIntro(answer.value, allSigned: allSigned, signedWorks: signedWorks)
      if checked.ok {
        let source = sourceWord(answer.source, reported: answer.sourceReported)
        span.end("success", ["source": .word(source)])
        saveSummary(job, orders: orders, intro: plainAnswer(checked.text), source: SourceTag(rawValue: source) ?? .IN_CLOUD,
                    model: answer.modelName)
        return
      }
    }
    if case .failed(.rateLimited, _) = outcome { app.cloudQuotaSpent = true }
    span.end("failed", ["source": .word("APP")])
    saveSummary(job, orders: orders, intro: Checks.codeSummaryIntro, source: .APP, model: nil)
  }

  private func saveSummary(_ job: JobRecord, orders: [Checks.SummaryOrder], intro: String, source: SourceTag, model: String?) {
    guard var j = app.job(job.id) else { return }
    let text = Checks.jobSummary(intro: intro, orders: orders, currency: job.currency)
    j.summary = JobSummaryRecord(text: text, source: source, model: model.map { String($0.prefix(60)) }, at: Dates.stamp())
    app.saveJob(j)
  }

  // MARK: Queue (spec 6.11)

  /// "Draft when signal is back": asks 18 or older first; No queues nothing. True when the draft waits in the queue.
  func queueDraft(_ o: OrderRecord, state: QueuedRequest.State) async -> Bool {
    app.draftRuns[o.id] = nil
    guard await app.adult(), let env = scopeEnvelope(o) else { return false }
    enqueue(feature: .scopeDraft, envelope: env, orderId: o.id, jobId: o.jobId, state: state)
    guard var next = app.order(o.id) else { return true }
    next.draftSource = .WAITING
    app.saveOrderRaw(next)
    return true
  }

  enum ClauseStep: Equatable {
    case preview(RequestEnvelope)
    /// No signal and no device model: the sheet now, and Send queues the read for when signal returns.
    case previewQueued(RequestEnvelope)
    case queued
    case run(deviceOnly: Bool)
    case nothing
  }

  /// What "Read my clause" does next: the preview sheet, a run, a wait for signal, or nothing.
  func clauseStep(text: String) async -> ClauseStep {
    // The queue sends later with no one there, so the yes is asked now, while the person is here (web readClauseRun).
    if !app.online && !deviceReady && app.config.isCloudOn && app.prefs.useCloud && app.prefs.adultConfirmed != false {
      guard await app.adult(), let env = clauseEnvelope(text: text) else { return .nothing }
      if !hasStandingConsent(.clauseCards) { return .previewQueued(env) }
      queueClause(text: text, words: nil)
      return .queued
    }
    if app.cloudOn && !hasStandingConsent(.clauseCards) && app.prefs.useCloud, let env = clauseEnvelope(text: text) {
      if await app.adult() { return .preview(env) }
      return deviceReady ? .run(deviceOnly: true) : .nothing
    }
    return .run(deviceOnly: !app.cloudOn)
  }


  /// Send on the sheet with no signal: the clause waits, and one clause_cards job holds the words that were shown.
  func queueClause(text: String, words: String?) {
    guard let env = clauseEnvelope(text: words ?? text) else { return }
    var c = app.clause ?? ClauseRecord(text: text, cards: [], updatedAt: Dates.stamp())
    c.text = text
    c.status = .waiting
    app.saveClause(c)
    enqueue(feature: .clauseCards, envelope: env, orderId: nil, jobId: nil, state: .signal)
    if let i = app.queued.indices.last {
      app.queued[i].approved = true
      app.queued[i].editedWords = words
    }
  }

  /// Drafts and clauses have editable words. A second reader request is built from the order and its saved lines.
  func queuedWords(_ item: QueuedRequest) -> String? {
    guard item.state == .signal || item.state == .cloud else { return nil }
    switch item.envelope.feature {
    case .scope_draft:
      guard let id = item.orderId, let order = app.order(id), order.status == .draft,
            order.draftRevision == item.envelope.targetRevision else { return nil }
      return item.editedWords ?? order.askScrubbed ?? order.ask
    case .clause_cards:
      guard let clause = app.clause, clause.draftRevision == item.envelope.targetRevision else { return nil }
      return item.editedWords ?? clause.text
    default:
      return nil
    }
  }

  /// Save the new preview and the words that rebuild it together, without starting a model call.
  func editQueued(_ id: String, words: String) -> Bool {
    guard let i = app.queued.firstIndex(where: { $0.id == id }), queuedWords(app.queued[i]) != nil else { return false }
    var item = app.queued[i]
    let text = clean(words)
    guard !text.isEmpty else { return false }
    switch item.envelope.feature {
    case .scope_draft:
      guard let id = item.orderId, let order = app.order(id), let job = app.job(order.jobId) else { return false }
      let ask = String(app.scrubbed(text, job: job).prefix(700))
      guard let envelope = scopeEnvelope(order, ask: ask) else { return false }
      item.editedWords = ask
      item.envelope = envelope
    case .clause_cards:
      let clause = String(text.prefix(6000))
      guard let envelope = clauseEnvelope(text: clause) else { return false }
      item.editedWords = clause
      item.envelope = envelope
    default:
      return false
    }
    app.queued[i] = item
    return true
  }

  /// A draft for this order waits in the queue for signal: the card says "Waiting for signal" (spec 3.7, 3.8).
  func waitsForSignal(_ orderId: String) -> Bool {
    app.queued.contains { $0.orderId == orderId && $0.feature == Feature.scopeDraft.rawValue && $0.state == .signal }
  }

  func enqueue(feature: Feature, envelope: RequestEnvelope, orderId: String?, jobId: String?, state: QueuedRequest.State) {
    app.queued.append(QueuedRequest(feature: feature.rawValue, envelope: envelope, orderId: orderId, jobId: jobId, state: state, createdAt: Date()))
  }

  /// Runs what waits when there is signal and the cloud is on. The queue only moves while the app is open.
  func runQueue() async {
    // Nobody is there to ask: a queued job sends only after a Yes to 18 or older.
    guard app.online, app.cloudOn, app.prefs.adultConfirmed == true else { return }
    for item in app.queued where item.state == .signal || item.state == .cloud {
      if item.editedWords != nil && queuedWords(item) == nil {
        app.removeQueued(item.id)
        continue
      }
      if let i = app.queued.firstIndex(where: { $0.id == item.id }) { app.queued[i].state = .running }
      if item.feature == Feature.scopeDraft.rawValue, let id = item.orderId {
        draft(orderId: id, cloudOnce: true, editedAsk: item.editedWords)
      }
      // A queued read sends only with the yes given when it was queued, or a standing yes.
      if item.feature == Feature.clauseCards.rawValue, item.approved || hasStandingConsent(.clauseCards), let text = app.clause?.text {
        readClause(text: text, deviceOnly: false, queued: item.envelope) { _ in }
      }
      if let i = app.queued.firstIndex(where: { $0.id == item.id }) { app.queued[i].state = .done }
    }
    for o in app.orders where o.secondReader?.status == .waiting && o.status == .draft { queueSecondReader(o) }
  }
}
