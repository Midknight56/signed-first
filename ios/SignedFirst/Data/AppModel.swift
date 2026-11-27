import Foundation
import FoundationModels
import HybridKit
import HybridKitFirebase
import Observation
#if DEBUG
import os
#endif
#if DEBUG
import HybridKitTesting
#endif
import SignedLogic

/// Signal from the system's network path, with an override so a screen test can show "No signal".
final class SignalHub: SignalSource, @unchecked Sendable {
  let path = PathSignal()
  private let lock = NSLock()
  private var forced = false

  var forcedOffline: Bool {
    get { lock.withLock { forced } }
    set { lock.withLock { forced = newValue } }
  }

  var isOnline: Bool { !forcedOffline && path.isOnline }
}

/// Values the cloud settings service gave (Remote Config in the app). Empty until a fetch worked; a debug run can set them.
final class RemoteValues: ConfigSource, @unchecked Sendable {
  private let lock = NSLock()
  private var values: [String: String] = [:]

  func string(_ key: String) -> String? { lock.withLock { values[key] } }
  func set(_ key: String, _ value: String) { lock.withLock { values[key] = value } }
}

/// The app's state and its acts. Until Firebase config files arrive, every record lives in the local store; the
/// Firestore stores take over at the first sign in (the lead wires that).
@MainActor @Observable
final class AppModel {
  let rules: Rules
  let matcher: Matcher
  let prompts: Prompts
  let guards: [String: SchemaGuard]
  let store: LocalStore
  let signal = SignalHub()
  let config: KitConfig
  let gate: ModelGate
  let backend: any ModelBackend
  /// The event ring (spec 4.9), kept on this device.
  let telemetry = Telemetry()
  let events: EventTable
  /// Delete my data clears the ring and nothing is logged after it in this run (spec 4.9).
  var eventsStopped = false
  var appOpenLogged = false
  /// Open replace_start spans, by the new draft's id.
  @ObservationIgnored var replaceSpans: [String: Span] = [:]
  #if DEBUG
  /// The scripted model of a screen run or a test, when this model has one.
  var fake: FakeBackend? { backend as? FakeBackend }
  #endif
  let remote = RemoteValues()
  let ledgerStore: DefaultsLedgerStore
  /// Firestore's offline cache and this install's id; nil with no Firebase (tests, debug runs).
  @ObservationIgnored var localCache: (any LocalCache)?
  let defaults: UserDefaults
  /// PDFs and CSVs made for the share sheet. Delete my data removes the folder.
  let shareFolder: URL
  let sharedURL: URL
  var ai: AIService!
  var clock: @Sendable () -> Date = { Date() }

  var business: BusinessRecord?
  var book: [PriceBookRecord] = []
  var jobs: [JobRecord] = []
  var orders: [OrderRecord] = []
  var clause: ClauseRecord?
  var prefs: Preferences
  var journal: [JournalEntry] = []
  /// The account the records sync to: Firestore when the app runs on Firebase, a test account in tests, else nil.
  @ObservationIgnored var account: (any SFAccount)?
  /// Record keys saved on this phone and not yet in the account (kept in unsynced.json beside the workspace).
  var unsynced: Set<String> = []
  /// Records that do not fit their schema: they wait here and are not sent (key: problems).
  var syncProblems: [String: [String]] = [:]
  var accountUid: String?
  /// Sync runs one after another on this chain.
  @ObservationIgnored var syncTask: Task<Void, Never>?
  /// The waits before a write the account did not take is tried again while online. These steps are ours, not spec B's
  /// (spec 6.8 step 8 only says a retry uses the same operation id): Android `Core.syncRetryDelaysMs`, from its
  /// emulator run of 18 Nov, where refused writes waited for a restart. A fixed list, so it ends; a new edit or the
  /// signal coming back starts it again. Tests make them short.
  @ObservationIgnored var syncRetryDelays: [Duration] = [.seconds(5), .seconds(15), .seconds(60), .seconds(300)]
  @ObservationIgnored var syncRetryRound = 0
  @ObservationIgnored var syncRetryTask: Task<Void, Never>?
  var gateState: ModelGate.State
  var online = true
  var cloudFetched = false
  var storeUnreadable = false
  var lastError: String?
  var draftRuns: [String: DraftRun] = [:]
  var readerRuns: Set<String> = []
  /// Saved on each change, so a job and its own yes survive a restart (web and Android keep theirs on disk too).
  var queued: [QueuedRequest] = [] { didSet { saveQueue() } }

  /// What goes up Remove: the job stops waiting. A removed second reader that still waits is turned off for the draft
  /// revision, so its chip says it is off (I13; web removeWaiting, Android Core.removeWaiting).
  func removeQueued(_ id: String) {
    guard let i = queued.firstIndex(where: { $0.id == id }) else { return }
    queued[i].state = .removed
    let job = queued[i]
    guard job.feature == Feature.secondReader.rawValue, let key = job.orderId, var o = order(key), o.secondReader?.status == .waiting else { return }
    o.secondReader = SecondReaderRecord(status: .off, forRevision: o.draftRevision)
    saveOrderRaw(o)
  }
  var sent: [SentRequest] = []
  var linkedEmail: String?
  /// Link Google: Firebase in the app, a fake in tests, nil with no config.
  var linker: (any GoogleLinker)?
  var cloudQuotaSpent = false
  /// The second reader's model has its own free daily limit: its 429 makes only the reader wait for the cloud.
  var readerQuotaSpent = false
  var lastChip: [String: ChipFacts] = [:]

  /// With no backend passed: the real one from `HybridStart` (Firebase, or `NoModelBackend` when the bundle has no
  /// config or this is a unit test host). Only a debug build run with `-fakeModel` gets the scripted fake.
  @MainActor
  static func defaultBackend(remoteDefaults: [String: String]) -> any ModelBackend {
    #if DEBUG
    if Launch.has("-fakeModel") { return FakeBackend([], availability: .available) }
    return HybridStart.backend(appCheck: .debug, remoteDefaults: remoteDefaults)
    #else
    return HybridStart.backend(appCheck: .appAttest, remoteDefaults: remoteDefaults)
    #endif
  }

  init(shared: URL? = nil, folder: URL? = nil, defaults: UserDefaults = .standard, backend: (any ModelBackend)? = nil,
       account: (any SFAccount)? = nil) {
    let url = shared ?? Bundle.main.url(forResource: "shared", withExtension: nil)!
    sharedURL = url
    rules = try! Rules(shared: url)
    matcher = Matcher(rules: rules)
    prompts = try! Prompts(shared: url)
    var schemas = (try? SchemaGuard.folder(url.appending(path: "schemas"))) ?? [:]
    if let orderSchema = schemas["order.schema.json"] {
      schemas["order.schema.json"] = OrderSchema.withDraftQuantityRule(orderSchema)
    }
    guards = schemas
    store = LocalStore(file: "workspace.json", folder: folder, guards: guards)
    self.defaults = defaults
    ledgerStore = DefaultsLedgerStore(defaults)
    shareFolder = folder?.appending(path: "share") ?? FileManager.default.temporaryDirectory.appending(path: "share")
    let model = (try? JSONSerialization.jsonObject(with: Data(contentsOf: url.appending(path: "rules/model-defaults.json")))) as? [String: Any] ?? [:]
    let kitDefaults: [String: String] = [
      "cloud_model_primary": model["cloud_model_primary"] as? String ?? "",
      "second_reader_model": model["second_reader_model"] as? String ?? "",
      "cloud_model_list": (model["cloud_model_list"] as? [String] ?? []).joined(separator: ","),
      "cloud_enabled": "false",
    ]
    let chosen = backend ?? Self.defaultBackend(remoteDefaults: kitDefaults)
    self.backend = chosen
    // A real backend reads the live Remote Config; a passed or scripted one reads the values a test or a debug run sets.
    let source: any ConfigSource = chosen is FirebaseBackend ? RemoteConfigSource() : remote
    events = EventTable(url: sharedURL.appending(path: "tables/events.json"))
    config = KitConfig(defaults: kitDefaults, allowList: Set(rules.allowList), source: source, store: UserDefaultsStore(defaults, prefix: "signedfirst."))
    let be = self.backend
    gate = ModelGate(read: { await be.deviceAvailability() }, initial: be.knownAvailability)
    gateState = gate.state
    prefs = Preferences(deviceId: Ids.make())
    reload()
    unsynced = loadUnsynced()
    self.account = account
    if account == nil, chosen is FirebaseBackend { self.account = FirestoreSFAccount() }
    if let saved: Preferences = store.get("preferences", "preferences", as: Preferences.self) { prefs = saved } else { savePrefs() }
    queued = loadQueue()
    signal.path.onChange = { [weak self] on in Task { @MainActor in self?.signalChanged(on) } }
    ai = AIService(app: self)
    #if DEBUG
    applyLaunchFlags()
    #endif
    if chosen is FirebaseBackend {
      localCache = FirebaseLocalCache()
      linker = FirebaseGoogleLinker()
      Task { [weak self] in
        await self?.retryInstallationDelete()
        guard await HybridStart.connect() else { return }
        self?.markCloudFetched()
        // A second reader that waited for the cloud to come on starts now.
        await self?.ai.runQueue()
        await self?.syncNow()
      }
    }
    Task { await refreshGate() }
  }

  // MARK: Loading

  /// A local file could not be read (damaged or locked): the screen says so, and nothing is saved over it until
  /// Try again reads it.
  func retryLoad() {
    for s in [store] { s.load() }
    reload()
  }

  func reload() {
    storeUnreadable = [store].contains { $0.loadError != nil }
    business = store.get("business", "business", as: BusinessRecord.self)
    book = store.all("price-item", as: PriceBookRecord.self).sorted { ($0.order, $0.id) < ($1.order, $1.id) }
    jobs = store.all("job", as: JobRecord.self).filter { $0.status != .deleted }.sorted { $0.updatedAt > $1.updatedAt }
    orders = store.all("order", as: OrderRecord.self).map { o in
      var o = o
      let parts = o.id.split(separator: "/", maxSplits: 1).map(String.init)
      o.jobId = parts.first ?? ""
      o.id = parts.count > 1 ? parts[1] : o.id
      return o
    }
    clause = store.get("clause", "clause", as: ClauseRecord.self)
    journal = store.all("local-journal", as: JournalEntry.self).sorted { $0.createdAt < $1.createdAt }
    gateState = gate.state
  }

  func savePrefs() { _ = put([("preferences", "preferences", prefs)]) }

  /// Writes records (each checked against its schema) in one file write, then reloads.
  @discardableResult
  func put(_ items: [(kind: String, id: String, value: any Encodable)]) -> Bool {
    do {
      try store.put(items)
      reload()
      markUnsynced(items.map { ($0.kind, $0.id) })
      return true
    } catch {
      lastError = "Not saved. \(error)"
      return false
    }
  }

  func refreshGate() async { gateState = await gate.check() }

  /// The Models button reads the device again and asks for new cloud settings when there is signal.
  func checkModels() async -> String? {
    await refreshGate()
    guard online else { return "models.checkNoSignal" }
    guard backend is FirebaseBackend else { return cloudFetched ? nil : "models.builtIn" }
    guard await FirebaseBase.fetchRemoteConfig(force: true) else { return "models.checkFailed" }
    markCloudFetched()
    await ai.runQueue()
    return nil
  }

  private func markCloudFetched() {
    config.markFetched()
    cloudFetched = true
    prefs.lastRemoteConfigFetch = Dates.stamp()
    savePrefs()
  }

  var firstRunDone: Bool { business != nil }

  /// A No to 18 or older keeps the cloud off (spec B 4.7 "Cloud off").
  var cloudOn: Bool { config.isCloudOn && online && prefs.adultConfirmed != false }

  var cloudOffKey: String {
    if prefs.adultConfirmed == false || !config.userCloudSwitch { return "cloud.offByUser" }
    return cloudFetched ? "cloud.region" : "cloud.access"
  }

  // MARK: 18 or older

  /// The What goes up sheet a model run waits on (the screen that started the run shows it).
  struct PreviewAsk: Identifiable {
    enum Decision: Equatable { case send(edited: String?, always: Bool), device, hand, cancel }
    var id = UUID()
    let feature: Feature
    let envelope: RequestEnvelope
    let words: String
    let answer: (Decision) -> Void
  }

  /// Questions wait in line: the sheet shows the first, and each gets exactly one answer, so no run is left waiting.
  private(set) var previewAsks: [PreviewAsk] = []
  var previewAsk: PreviewAsk? { previewAsks.first }

  func askPreview(feature: Feature, envelope: RequestEnvelope, words: String) async -> PreviewAsk.Decision {
    await withCheckedContinuation { c in
      let id = UUID()
      previewAsks.append(PreviewAsk(id: id, feature: feature, envelope: envelope, words: words) { [weak self] d in
        guard let self, self.previewAsks.contains(where: { $0.id == id }) else { return }
        self.previewAsks.removeAll { $0.id == id }
        c.resume(returning: d)
      })
    }
  }

  /// The 18 or older question is up (the root view shows it).
  var asksAge = false
  @ObservationIgnored private var ageWaiters: [CheckedContinuation<Bool, Never>] = []

  /// The saved answer; with none, asks once (every caller waiting gets the same answer). `ask` false: no answer is No.
  func adult(ask: Bool = true) async -> Bool {
    if let a = prefs.adultConfirmed { return a }
    guard ask else { return false }
    asksAge = true
    return await withCheckedContinuation { ageWaiters.append($0) }
  }

  func answerAge(_ yes: Bool) {
    saveAdult(yes)
    asksAge = false
    let waiting = ageWaiters
    ageWaiters = []
    for w in waiting { w.resume(returning: yes) }
  }

  /// Saves the answer. No turns the cloud off; Yes turns it on.
  func saveAdult(_ yes: Bool) {
    prefs.adultConfirmed = yes
    prefs.useCloud = yes
    config.setUserCloudSwitch(yes)
    savePrefs()
  }

  /// The Use the cloud switch in Settings.
  func setCloud(_ on: Bool) {
    log("cloud_switch", ["on": .word(on ? "true" : "false")])
    prefs.useCloud = on
    config.setUserCloudSwitch(on)
    savePrefs()
  }

  func signalChanged(_ on: Bool) {
    online = signal.isOnline
    syncRetryRound = 0
    Task {
      await retryInstallationDelete()
      await ai.runQueue()
      await syncNow()
    }
  }

  /// A Delete my data whose Firebase install id step failed with no signal tries that step again at start and when
  /// signal returns (kit `installationsDeletePending`, kept across restarts).
  func retryInstallationDelete() async {
    guard localCache != nil, online, FirebaseBase.installationsDeletePending else { return }
    try? await FirebaseBase.deleteInstallation()
  }

  /// Screen tests and the sync chip read the same flag.
  func setOffline(_ off: Bool) {
    signal.forcedOffline = off
    online = signal.isOnline
  }

  // MARK: Top bar words

  /// Spec B top bar: "the count is queued cloud jobs plus writes the account has not taken yet" (Android
  /// `Core.waitingCount`: pending jobs plus the unsynced list). A signed order is in the unsynced list until it is up.
  var waitingCount: Int {
    queued.filter { $0.state != .removed && $0.state != .done }.count + unsynced.count
  }

  /// With signal, what the account has not taken is "not saved to your account yet"; "waiting for signal" is only for no
  /// signal (spec B top bar, Android syncWords).
  var syncWords: String {
    let n = waitingCount
    if n > 0 { return online ? T("sync.sending", ["n": n]) : T("sync.waiting", ["n": n]) }
    return online ? T("sync.saved") : T("sync.noSignal")
  }

  // MARK: Setup

  struct SetupForm {
    var businessName = ""
    var currency: Currency = Currency.forRegion(Locale.current.region?.identifier)
    var tradeRatesCents: [String: Int] = [:]
    var markupBp = 0
    var taxLabel = "Tax"
    var taxBp = 0
    var starter = true
  }

  func setupError(_ f: SetupForm) -> String? {
    if clean(f.businessName).isEmpty { return T("setup.error") }
    if !f.tradeRatesCents.values.contains(where: { $0 > 0 }) { return T("rates.err") }
    return nil
  }

  @discardableResult
  func saveSetup(_ f: SetupForm) -> Bool {
    // First run only: a saved business is never set up again (a second Setup would add a second price book).
    guard business == nil, setupError(f) == nil else { return false }
    let now = Dates.stamp()
    let rates = f.tradeRatesCents.filter { $0.value > 0 }
    let b = BusinessRecord(businessName: clean(f.businessName), currency: f.currency, taxLabel: f.taxLabel, taxBp: f.taxBp,
                           markupBp: f.markupBp, tradeRates: rates, usedReadyWorkspace: false, createdAt: now, updatedAt: now)
    var items: [(kind: String, id: String, value: any Encodable)] = [("business", "business", b)]
    if f.starter { items += starterItems(currency: f.currency).map { ("price-item", $0.id, $0.record) } }
    return put(items)
  }

  func saveBusiness(_ b: BusinessRecord) -> Bool {
    var next = b
    next.updatedAt = Dates.stamp()
    return put([("business", "business", next)])
  }

  func completeTour() {
    prefs.tourDone = true
    savePrefs()
  }

  // MARK: Price book

  func starterItems(currency: Currency) -> [(id: String, record: PriceBookRecord)] {
    let file = (try? JSONSerialization.jsonObject(with: Data(contentsOf: sharedURL.appending(path: "fixtures/starter-book.json")))) as? [String: Any]
    let rows = file?["items"] as? [[String: Any]] ?? []
    let now = Dates.stamp()
    return rows.enumerated().compactMap { i, row in
      guard let data = try? JSONSerialization.data(withJSONObject: row),
            let item = try? JSONDecoder().decode(PriceItem.self, from: data) else { return nil }
      let r = PriceBookRecord(kind: item.kind, currency: currency, name: item.name, aliases: item.aliases, trade: item.trade,
                              unit: item.unit, minutesPerUnit: item.minutesPerUnit, unitPriceCents: item.unitPriceCents,
                              clientCanSupply: item.clientCanSupply, confirmed: false, order: book.count + i, createdAt: now, updatedAt: now)
      return (item.id, r)
    }
  }

  func loadStarterBook() {
    guard let b = business else { return }
    let have = Set(book.map(\.id))
    _ = put(starterItems(currency: b.currency).filter { !have.contains($0.id) }.map { ("price-item", $0.id, $0.record) })
  }

  /// A new id is made on the device, so an item can be made with no signal.
  func savePriceItem(_ item: PriceBookRecord) -> Bool {
    var next = item
    if next.id.isEmpty {
      next.id = Ids.make()
      next.order = (book.map(\.order).max() ?? -1) + 1
    }
    next.updatedAt = Dates.stamp()
    return put([("price-item", next.id, next)])
  }

  func deletePriceItem(_ id: String) {
    do {
      try store.remove([("price-item", id)])
      reload()
    } catch { lastError = "Not deleted. \(error)" }
  }

  var unconfirmedIds: Set<String> { Set(book.filter { !$0.confirmed }.map(\.id)) }
  var bookItems: [PriceItem] { book.map(\.item) }

  func confirmPrice(_ id: String) {
    guard var item = book.first(where: { $0.id == id }) else { return }
    item.confirmed = true
    _ = savePriceItem(item)
    for o in orders where o.status == .draft && o.lines.contains(where: { $0.taskItemId == id || $0.materials.contains { $0.itemId == id } }) {
      _ = saveOrder(o)
    }
  }

  // MARK: Jobs

  func makeJob(name: String, client: String, site: String, contact: String, contractCents: Int?) -> JobRecord? {
    guard let b = business else { return nil }
    let now = Dates.stamp()
    let job = JobRecord(id: Ids.make(), jobKey: Ids.make(), currency: b.currency, name: String(clean(name).prefix(60)),
                        clientName: clean(client).isEmpty ? nil : clean(client), siteAddress: clean(site).isEmpty ? nil : clean(site),
                        clientContact: clean(contact).isEmpty ? nil : clean(contact), contractCents: contractCents,
                        rollup: Rollup(signedCount: 0, signedTotalCents: 0, signedDays: 0, draftCount: 0), createdAt: now, updatedAt: now)
    return put([("job", job.id, job)]) ? job : nil
  }

  @discardableResult
  func saveJob(_ job: JobRecord) -> Bool {
    var next = job
    next.updatedAt = Dates.stamp()
    return put([("job", next.id, next)])
  }

  func job(_ id: String) -> JobRecord? { jobs.first { $0.id == id } }

  func orders(of job: JobRecord) -> [OrderRecord] { orders.filter { $0.jobId == job.id }.sorted { $0.number > $1.number } }

  func order(_ id: String) -> OrderRecord? { orders.first { $0.id == id } }

  /// A job can be deleted when every extra on it is a draft, or it has none (spec 3.5).
  func canDelete(_ job: JobRecord) -> Bool { orders(of: job).allSatisfy { $0.status == .draft } }

  /// Deletes the drafts and sets the job's status to deleted; the record stays until Delete my data (spec 3.5).
  func deleteJob(_ job: JobRecord) {
    guard canDelete(job) else { return }
    var next = job
    next.status = .deleted
    next.updatedAt = Dates.stamp()
    do {
      try store.remove(orders(of: job).map { ("order", "\(job.id)/\($0.id)") })
      try store.put([("job", job.id, next)])
      reload()
    } catch { lastError = "Not deleted. \(error)" }
  }

  /// The running total of a job (spec 6.2): signed orders in the job's currency only.
  func rollup(for job: JobRecord) -> Rollup {
    let mine = orders(of: job)
    let signed = mine.filter { $0.status == .signed && $0.rates.currency == job.currency }
    return Rollup(signedCount: signed.count, signedTotalCents: signed.reduce(0) { $0 + $1.totals.totalCents },
                  signedDays: signed.reduce(0) { $0 + $1.daysAdded }, draftCount: mine.filter { $0.status == .draft }.count)
  }

  func jobNowCents(_ job: JobRecord) -> Int { (job.contractCents ?? 0) + rollup(for: job).signedTotalCents }

  func openJobs() -> [JobRecord] { jobs.filter { $0.status == .open } }

  // MARK: Clause

  func saveClause(_ c: ClauseRecord) {
    var next = c
    next.updatedAt = Dates.stamp()
    _ = put([("clause", "clause", next)])
    for o in orders where o.status == .draft { _ = saveOrder(o, bumpRevision: false) }
  }

  // MARK: Sign out

  /// Spec 3.19 (web domain/account.ts): signed records not yet synced block an ordinary sign out; other changes that
  /// wait (queued cloud jobs and records not synced) only ask first.
  enum SignOutAsk: Equatable { case none, changes(Int), signed(Int) }

  var unsyncedSigned: Int { journal.filter { $0.state == .local || $0.state == .pending || $0.state == .failed }.count }

  /// SF-PARITY W4: records the account has not taken yet (drafts, a deleted draft, jobs, price book, business, clause).
  /// Signed and void orders are left out: the journal counts them.
  var unsyncedChanges: Int {
    unsynced.filter { key in
      let p = key.split(separator: "/")
      guard p.first == "order", p.count >= 3, let o = orders.first(where: { $0.id == p[2] }) else { return true }
      return o.status != .signed && o.status != .void
    }.count
  }

  func signOutAsk() -> SignOutAsk {
    if unsyncedSigned > 0 { return .signed(unsyncedSigned) }
    let waiting = queued.filter { $0.state != .done && $0.state != .removed }.count + unsyncedChanges
    return waiting > 0 ? .changes(waiting) : .none
  }

  // MARK: Queue

  static let queueKey = "signedfirst.queue"

  /// A run the app closed in the middle of waits for signal again; finished and removed jobs are not kept.
  private func loadQueue() -> [QueuedRequest] {
    guard let data = defaults.data(forKey: Self.queueKey), let list = try? JSONDecoder().decode([QueuedRequest].self, from: data) else { return [] }
    return list.map { var q = $0; if q.state == .running { q.state = .signal }; return q }
  }

  private func saveQueue() {
    let live = queued.filter { $0.state != .done && $0.state != .removed }
    if live.isEmpty { defaults.removeObject(forKey: Self.queueKey); return }
    if let data = try? JSONEncoder().encode(live) { defaults.set(data, forKey: Self.queueKey) }
  }

  // MARK: Erase

  /// Delete my data, local part (spec 4.8): every record, the preferences and the flags.
  /// Delete my data on this iPhone.
  /// The kit's own stores go too: its UserDefaults keys, the ledger, and with Firebase the Firestore cache and the install
  /// id. With no signal the install id stays (the call needs the network) and everything else is still cleared.
  /// Delete my data everywhere (the Delete my data screen): the account copy first, then this iPhone. False when the
  /// account part stopped or there is no signal: everything stays, and Retry deletion runs it again.
  func deleteEverywhere() async -> Bool {
    guard await deleteAccountCopy() else { return false }
    await deleteMyData()
    return true
  }

  func deleteMyData() async {
    eraseLocal()
    do {
      try await deleteDeviceData(stores: [UserDefaultsStore(defaults)], ledger: ledgerStore, cache: localCache)
    } catch {
      #if DEBUG
      os_log("delete my data: %{public}@", String(describing: error))
      #endif
    }
  }

  func eraseLocal() {
    telemetry.clear()
    eventsStopped = true
    try? store.clear()
    saveUnsynced([])
    syncProblems = [:]
    try? FileManager.default.removeItem(at: shareFolder)
    for key in defaults.dictionaryRepresentation().keys where key.hasPrefix("signedfirst.") { defaults.removeObject(forKey: key) }
    business = nil
    book = []
    jobs = []
    orders = []
    clause = nil
    journal = []
    queued = []
    sent = []
    draftRuns = [:]
    // Nothing is written back: the fresh preferences are saved with the next change, or at the next start.
    prefs = Preferences(deviceId: Ids.make())
  }
}

extension Currency {
  /// The default from the device's region (spec 3.2): CA to CAD, US to USD, GB to GBP, AU to AUD, NZ to NZD, euro countries
  /// to EUR, anything else USD.
  static func forRegion(_ region: String?) -> Currency {
    switch region {
    case "CA": .CAD
    case "GB": .GBP
    case "AU": .AUD
    case "NZ": .NZD
    case "AT", "BE", "CY", "DE", "EE", "ES", "FI", "FR", "GR", "HR", "IE", "IT", "LT", "LU", "LV", "MT", "NL", "PT", "SI", "SK": .EUR
    default: .USD
    }
  }
}

/// Text trimmed the way JavaScript trims it.
func clean(_ s: String) -> String { s.trimmingCharacters(in: .whitespacesAndNewlines) }

extension AppModel {
  /// The reader chip's words: a reader that could not run because its model's free limit is used up waits for the cloud.
  func readerKey(_ r: SecondReaderRecord?) -> String {
    switch r?.status {
    case .agrees: "reader.agrees"
    case .failed: "reader.failed"
    case .unavailable: readerQuotaSpent ? "cloud.quota" : "reader.unavailable"
    case .off: "reader.off"
    case .seen: "reader.seen"
    case .missed: "reader.missed"
    default: readerQuotaSpent ? "cloud.quota" : "reader.waiting"
    }
  }
}
