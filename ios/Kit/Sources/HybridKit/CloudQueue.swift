import Foundation

/// A cloud job that waits for signal or quota. The app keeps the payload itself on the device when it is big or
/// private (`payloadRef`), so only small, scrubbed text sits in the job.
public struct CloudJob: Codable, Sendable, Equatable, Identifiable {
  public enum Status: String, Codable, Sendable {
    case waiting
    case running
    /// Every cloud model in the list is out of quota; `nextTryAt` says when to look again.
    case waitingQuota = "waiting_quota"
    case done
    case failed
    case removed
    /// Sign in or App Check still refused after the one refresh (V48). It does not run by itself and steps no model;
    /// the app shows it and "Try now" runs it again once access is back.
    case blocked
    /// The source draft was edited or confirmed before the answer came back (spec C 3747). The result is kept for
    /// "Review returned lines" and never applied; it never runs again. Listed apart from waiting and failed.
    case superseded

    /// A word this kit does not know (a newer kit wrote it) reads as waiting, the same fallback as Android's
    /// JobStatus.fromWord, so one job never stops the whole queue file from loading.
    public init(from decoder: any Decoder) throws {
      let word = try decoder.singleValueContainer().decode(String.self)
      self = Status(rawValue: word) ?? .waiting
    }
  }

  public var id: String
  public var kind: String
  public var feature: String
  /// Only one live job per target (for example one second reader per draft).
  public var target: String?
  public var payload: String
  public var payloadRef: String?
  public var bytes: Int
  public var deviceId: String
  public var status: Status
  public var attempts: Int
  public var modelIndex: Int
  /// 429 answers in a row on the current model.
  public var quotaHits: Int
  public var nextTryAt: Date
  public var claimedBy: String?
  public var claimUntil: Date?
  public var lastError: FailureKind?
  public var result: String?
  public var createdAt: Date
  public var updatedAt: Date
  /// The person pressed Send on the What goes up sheet for this job. Optional so jobs saved before it still load.
  public var approved: Bool?
  /// Without it the job needs a standing yes when it runs.
  public var isApproved: Bool { approved == true }
  /// True when a run lapsed with no saved answer and the policy holds lapsed runs (spec C R10): the call may have
  /// reached the cloud, so the job is `failed` and never sent again by itself. `runNow` clears it. Optional so jobs
  /// saved before it still load.
  public var uncertain: Bool?
  /// The source draft's version when the job was queued. A different version when the answer comes back makes the job
  /// `superseded` (spec C 3747). Optional so jobs saved before it still load; those are never superseded.
  public var sourceVersion: String?

  public init(
    id: String, kind: String, feature: String, target: String? = nil, payload: String, payloadRef: String? = nil,
    deviceId: String, now: Date, approved: Bool = false
  ) {
    self.id = id
    self.kind = kind
    self.feature = feature
    self.target = target
    self.payload = payload
    self.payloadRef = payloadRef
    self.bytes = payload.utf8.count
    self.deviceId = deviceId
    self.status = .waiting
    self.attempts = 0
    self.modelIndex = 0
    self.quotaHits = 0
    self.nextTryAt = now
    self.createdAt = now
    self.updatedAt = now
    self.approved = approved ? true : nil
  }

  public var isLive: Bool { status == .waiting || status == .running || status == .waitingQuota }
}

/// Each app's own numbers for the queue: back off, model step, give up and claim times.
public struct QueuePolicy: Sendable {
  public enum ListSpent: Sendable {
    /// Wait until the top of the next hour with `waitingQuota`, then start the list again.
    case waitUntilNextHour
    /// Go back to the first model and keep the normal wait.
    case wrap
  }

  /// The wait after the n-th failed try (n starts at 1).
  public var wait: @Sendable (Int) -> Duration
  /// Extra random wait, 0 up to this many seconds, so devices do not retry together.
  public var jitterSeconds: Double
  /// Move to the next model after this many 429s in a row on one model.
  public var rateLimitsPerStep: Int
  public var listSpent: ListSpent
  /// After this many tries the job is `failed`. Nil means never.
  public var maxAttempts: Int?
  /// How long a claim holds before another device may take the job.
  public var claimFor: Duration
  /// The shortest gap between two cloud calls from this device.
  public var minGap: Duration
  /// HTTP 500 and 503 retries inside one try, with these waits, before it counts as a failure.
  public var busyRetries: [Duration]
  /// A run whose claim lapsed with no answer saved. False: it is claimed again (spec B V45). True: it may have reached
  /// the cloud, so it is held `failed` with `uncertain` until `runNow` (spec C R10).
  public var holdLapsed: Bool

  public init(
    wait: @escaping @Sendable (Int) -> Duration,
    jitterSeconds: Double = 0,
    rateLimitsPerStep: Int = 1,
    listSpent: ListSpent = .wrap,
    maxAttempts: Int? = 8,
    claimFor: Duration = .seconds(120),
    minGap: Duration = .seconds(4),
    busyRetries: [Duration] = [.seconds(2), .seconds(4), .seconds(8)],
    holdLapsed: Bool = false
  ) {
    self.wait = wait
    self.jitterSeconds = jitterSeconds
    self.rateLimitsPerStep = rateLimitsPerStep
    self.listSpent = listSpent
    self.maxAttempts = maxAttempts
    self.claimFor = claimFor
    self.minGap = minGap
    self.busyRetries = busyRetries
    self.holdLapsed = holdLapsed
  }

  /// Highwater List: min(15 s x 2^n, 15 min) plus 0 to 5 s; step after 2 in a row; list spent waits for the hour;
  /// failed after 20 tries, so try 21 needs a tap (spec C R39, as the web app); a lapsed run is held (spec C R10).
  public static let lossList = QueuePolicy(
    wait: { n in .seconds(min(15 * pow(2, Double(n - 1)), 900)) },
    jitterSeconds: 5, rateLimitsPerStep: 2, listSpent: .waitUntilNextHour, maxAttempts: 20,
    claimFor: .seconds(600), minGap: .seconds(4), holdLapsed: true
  )

  /// Signed First: min(30 min, 30 s x 2^attempts); step on each 429; failed after 8; claim 2 minutes.
  public static let signedFirst = QueuePolicy(
    wait: { n in .seconds(min(1800, 30 * pow(2, Double(n)))) },
    rateLimitsPerStep: 1, listSpent: .wrap, maxAttempts: 8, claimFor: .seconds(120), minGap: .seconds(4)
  )

  /// Chalk Ticket: 1, 5, 30, then 120 minutes; step each time and wrap; failed after 8; claim 10 minutes.
  public static let chalkTicket = QueuePolicy(
    wait: { n in .seconds([60, 300, 1800, 7200][min(max(n, 1), 4) - 1]) },
    rateLimitsPerStep: 1, listSpent: .wrap, maxAttempts: 8, claimFor: .seconds(600), minGap: .seconds(4)
  )
}

/// Where jobs live. Firestore with its offline cache in the app; memory in tests.
public protocol JobStore: Sendable {
  func all() async throws -> [CloudJob]
  func save(_ job: CloudJob) async throws
  /// Marks the job `running` for this device if it is free. Must be one transaction.
  func claim(id: String, by device: String, now: Date, until: Date) async throws -> Bool
  /// Empties the jobs this store holds on the iPhone ("Delete my data").
  func clearLocal() async throws
}

extension JobStore {
  /// A store of the app's own (files on the iPhone) must say how; there is no silent default.
  public func clearLocal() async throws { throw CannotClear(what: String(describing: Self.self)) }
}

public actor MemoryJobStore: JobStore {
  private var jobs: [String: CloudJob] = [:]

  public init(_ jobs: [CloudJob] = []) {
    for job in jobs { self.jobs[job.id] = job }
  }

  public func all() -> [CloudJob] { jobs.values.sorted { $0.createdAt < $1.createdAt } }
  public func save(_ job: CloudJob) { jobs[job.id] = job }
  public func clearLocal() { jobs.removeAll() }

  public func claim(id: String, by device: String, now: Date, until: Date) -> Bool {
    guard var job = jobs[id] else { return false }
    let free = job.status == .waiting || job.status == .waitingQuota
      || (job.status == .running && (job.claimUntil ?? .distantPast) <= now)
    guard free else { return false }
    job.status = .running
    job.claimedBy = device
    job.claimUntil = until
    job.updatedAt = now
    jobs[id] = job
    return true
  }
}

/// Runs waiting jobs when there is signal, one cloud call at a time, with each app's back off numbers.
public actor CloudQueue {
  /// Does the cloud work for one kind of job and returns the result text. `model` is the cloud model to use.
  public typealias Handler = @Sendable (CloudJob, String) async throws -> String

  private let store: any JobStore
  private let policy: QueuePolicy
  private let clock: any Clock
  private let signal: any SignalSource
  private let cloudSwitch: any CloudSwitch
  private let deviceId: String
  private let models: @Sendable (String) -> [String]
  private let random: @Sendable () -> Double
  private var handlers: [String: Handler] = [:]
  private var lastCall: Date?
  private var newId: @Sendable () -> String
  private let refreshAuth: @Sendable () async -> Void
  private let hasStandingYes: @Sendable (String) -> Bool
  private let sourceVersion: (@Sendable (CloudJob) async -> String?)?

  public init(
    store: any JobStore,
    policy: QueuePolicy,
    clock: any Clock = SystemClock(),
    signal: any SignalSource,
    cloudSwitch: any CloudSwitch,
    deviceId: String,
    models: @escaping @Sendable (String) -> [String],
    /// Read at each run: is there a standing yes to send this feature to the cloud now (for example "do not ask again"
    /// on the What goes up sheet)? A job runs only when the person approved it with Send, or this says yes. A yes
    /// withdrawn or deleted after the job was queued stops it; the job waits, untouched, until a yes comes back.
    hasStandingYes: @escaping @Sendable (String) -> Bool,
    random: @escaping @Sendable () -> Double = { Double.random(in: 0...1) },
    newId: @escaping @Sendable () -> String = { UUID().uuidString },
    refreshAuth: @escaping @Sendable () async -> Void = {},
    /// The source draft's version now, for a job queued with a `sourceVersion`. A different value when the answer
    /// comes back makes the job `superseded` with its result kept (spec C 3747). Nil: never superseded this way.
    sourceVersion: (@Sendable (CloudJob) async -> String?)? = nil
  ) {
    self.sourceVersion = sourceVersion
    self.store = store
    self.policy = policy
    self.clock = clock
    self.signal = signal
    self.cloudSwitch = cloudSwitch
    self.deviceId = deviceId
    self.models = models
    self.random = random
    self.newId = newId
    self.refreshAuth = refreshAuth
    self.hasStandingYes = hasStandingYes
  }

  public func register(kind: String, handler: @escaping Handler) {
    handlers[kind] = handler
  }

  /// Adds a job, or updates the payload of the live job for the same target. `approved`: the person pressed Send for
  /// this job; a new send on the same target carries its own yes, not the old one.
  @discardableResult
  public func enqueue(
    kind: String, feature: String, target: String? = nil, payload: String, payloadRef: String? = nil, approved: Bool = false,
    sourceVersion: String? = nil
  ) async throws -> CloudJob {
    let now = clock.now()
    if let target, var live = try await store.all().first(where: { $0.target == target && $0.isLive }) {
      live.payload = payload
      live.payloadRef = payloadRef
      live.bytes = payload.utf8.count
      live.approved = approved ? true : nil
      live.sourceVersion = sourceVersion
      live.updatedAt = now
      if live.status == .running {
        // A call already running is for the old words: its claim ends here, so its answer is dropped and the new
        // words run next (V46). Before, the new words were not saved at all while a call ran.
        live.status = .waiting
        live.claimedBy = nil
        live.claimUntil = nil
        live.nextTryAt = now
      }
      try await store.save(live)
      return live
    }
    var job = CloudJob(
      id: newId(), kind: kind, feature: feature, target: target, payload: payload, payloadRef: payloadRef,
      deviceId: deviceId, now: now, approved: approved
    )
    job.sourceVersion = sourceVersion
    try await store.save(job)
    return job
  }

  /// The person edited or confirmed the draft by hand: the job stops for good; a running call's answer is dropped.
  public func supersede(id: String) async throws {
    guard var job = try await store.all().first(where: { $0.id == id }), job.status != .done, job.status != .removed else { return }
    job.status = .superseded
    job.claimedBy = nil
    job.claimUntil = nil
    job.updatedAt = clock.now()
    try await store.save(job)
  }

  /// Jobs whose draft changed before the answer came back: listed apart, never applied (spec C 4048).
  public func supersededCount() async throws -> Int {
    try await store.all().filter { $0.status == .superseded }.count
  }

  public func remove(id: String) async throws {
    guard var job = try await store.all().first(where: { $0.id == id }) else { return }
    job.status = .removed
    job.updatedAt = clock.now()
    try await store.save(job)
  }

  /// "Run now": clears the wait so the next pass runs it.
  public func runNow(id: String) async throws {
    guard var job = try await store.all().first(where: { $0.id == id }), job.status != .superseded else { return }
    if job.status == .failed || job.status == .waitingQuota || job.status == .blocked { job.status = .waiting }
    if job.uncertain == true { job.uncertain = false }
    job.nextTryAt = clock.now()
    job.updatedAt = clock.now()
    try await store.save(job)
    try await runDue()
  }

  /// "Delete my data": empties the jobs held on this iPhone. Handlers stay registered.
  public func clearLocal() async throws {
    try await store.clearLocal()
    lastCall = nil
  }

  /// Live jobs per feature, for the ledger's "waiting" column.
  public func waitingCounts() async throws -> [String: Int] {
    var counts: [String: Int] = [:]
    for job in try await store.all() where job.isLive { counts[job.feature, default: 0] += 1 }
    return counts
  }

  /// Failed jobs held after a lapsed run (spec C R10): shown with a Try now, never sent again by itself.
  public func uncertainCount() async throws -> Int {
    try await store.all().filter { $0.status == .failed && $0.uncertain == true }.count
  }

  /// Jobs stopped by sign in or App Check after the one refresh: the app asks the person to sign in again.
  public func blockedCount() async throws -> Int {
    try await store.all().filter { $0.status == .blocked }.count
  }

  /// True when at least one job waits only for quota: the app shows "waiting for the cloud".
  public func isWaitingForQuota() async throws -> Bool {
    try await store.all().contains { $0.status == .waitingQuota }
  }

  /// Runs every job that is due now. Returns the ids that finished.
  @discardableResult
  public func runDue() async throws -> [String] {
    let now = clock.now()
    // Held before the signal and cloud checks, so the app can show the job as uncertain offline too.
    if policy.holdLapsed {
      for var job in try await store.all() where job.status == .running && (job.claimUntil ?? .distantPast) <= now {
        job.status = .failed
        job.uncertain = true
        job.claimedBy = nil
        job.claimUntil = nil
        job.updatedAt = now
        try await store.save(job)
      }
    }
    guard signal.isOnline, cloudSwitch.isCloudOn else { return [] }
    var finished: [String] = []
    let due = try await store.all().filter { job in
      let stale = !policy.holdLapsed && job.status == .running && (job.claimUntil ?? .distantPast) <= now
      let hasYes = job.isApproved || hasStandingYes(job.feature)
      return (job.status == .waiting || job.status == .waitingQuota || stale) && job.nextTryAt <= now && hasYes
    }
    for job in due {
      if try await runOne(job) { finished.append(job.id) }
      guard signal.isOnline, cloudSwitch.isCloudOn else { break }
    }
    return finished
  }

  private func runOne(_ original: CloudJob) async throws -> Bool {
    guard let handler = handlers[original.kind] else { return false }
    let list = models(original.feature)
    guard !list.isEmpty else { return false }
    let claimUntil = clock.now().addingTimeInterval(policy.claimFor.seconds)
    guard try await store.claim(id: original.id, by: deviceId, now: clock.now(), until: claimUntil) else { return false }

    if let lastCall {
      let since = clock.now().timeIntervalSince(lastCall)
      if since < policy.minGap.seconds { try await clock.sleep(for: .seconds(policy.minGap.seconds - since)) }
    }
    lastCall = clock.now()

    var job = try await store.all().first(where: { $0.id == original.id }) ?? original
    let model = list[min(job.modelIndex, list.count - 1)]
    do {
      let result = try await callWithRetries(handler, job, model)
      guard try await stillOurs(job.id, claimUntil: claimUntil) else { return false }
      job.result = result
      job.status = .done
      if let version = job.sourceVersion, let read = sourceVersion, await read(job) != version { job.status = .superseded }
      job.quotaHits = 0
      job.lastError = nil
      job.claimedBy = nil
      job.claimUntil = nil
      job.updatedAt = clock.now()
      try await store.save(job)
      return true
    } catch {
      guard try await stillOurs(job.id, claimUntil: claimUntil) else { return false }
      let kind = FailureClassifier.tooBigForQuota(
        FailureClassifier.classify(error), limit: FailureClassifier.inputTokenLimit(error), bytes: job.bytes)
      try await fail(&job, kind: kind, retryAfter: FailureClassifier.retryAfter(error), listCount: list.count)
      try await store.save(job)
      return false
    }
  }

  /// An answer counts only while this run still holds the job: still running, claimed by this device, with this
  /// claim's time. A lapsed claim another device took (V45), a Remove or a new send on the same target (V46) drop it.
  private func stillOurs(_ id: String, claimUntil: Date) async throws -> Bool {
    guard let current = try await store.all().first(where: { $0.id == id }),
          current.status == .running, current.claimedBy == deviceId, let until = current.claimUntil else { return false }
    // A file store may round the date a little; two claims are seconds apart.
    return abs(until.timeIntervalSince(claimUntil)) < 0.01
  }

  /// One try: 500 and 503 wait and retry inside it; a 401 or 403 refreshes the credentials once and retries once.
  private func callWithRetries(_ handler: Handler, _ job: CloudJob, _ model: String) async throws -> String {
    var busyTries = 0
    var refreshed = false
    while true {
      do {
        return try await handler(job, model)
      } catch {
        switch FailureClassifier.classify(error) {
        case .serverBusy where busyTries < policy.busyRetries.count:
          try await clock.sleep(for: policy.busyRetries[busyTries])
          busyTries += 1
        case let kind where !refreshed && [.appCheck, .unauthenticated, .forbidden].contains(kind):
          refreshed = true
          await refreshAuth()
        default:
          throw error
        }
      }
    }
  }

  private func fail(_ job: inout CloudJob, kind: FailureKind, retryAfter: TimeInterval? = nil, listCount: Int) async throws {
    let now = clock.now()
    job.claimedBy = nil
    job.claimUntil = nil
    job.updatedAt = now

    switch kind {
    case .offline, .cloudOff:
      // Nothing was spent; run again when the signal is back.
      job.status = .waiting
      job.nextTryAt = now
      return
    case .appCheck, .unauthenticated:
      // Still refused after the one refresh: no access, not a bad job. No try counted, no model step (V48).
      job.status = .blocked
      job.lastError = kind
      return
    case .forbidden, .tooLarge, .badRequest:
      job.status = .failed
      job.lastError = kind
      return
    default:
      break
    }

    job.attempts += 1
    job.lastError = kind
    var asked: TimeInterval?
    if kind == .rateLimited {
      // A wait longer than the backoff cap means this model is spent now: step down at once. Another model does not
      // inherit this model's wait; a shorter wait is kept.
      let cap = policy.wait(policy.maxAttempts ?? 32).seconds
      let spentNow = (retryAfter ?? 0) > cap
      let before = job.modelIndex
      job.quotaHits = spentNow ? max(job.quotaHits + 1, policy.rateLimitsPerStep) : job.quotaHits + 1
      if job.quotaHits >= policy.rateLimitsPerStep {
        job.quotaHits = 0
        job.modelIndex += 1
      }
      if !(spentNow && job.modelIndex != before) { asked = retryAfter }
    } else if kind == .serverBusy || kind == .timeout {
      // Busy past its quick retries, or too slow: the next try uses the next model in the config's order, wrapping at
      // the end. Before, the job kept a busy first model and never reached the next one. maxAttempts still caps it.
      job.quotaHits = 0
      job.modelIndex = (job.modelIndex + 1) % max(1, listCount)
    } else {
      job.quotaHits = 0
    }

    if let max = policy.maxAttempts, job.attempts >= max {
      job.status = .failed
      return
    }

    if job.modelIndex >= listCount {
      job.modelIndex = 0
      if policy.listSpent == .waitUntilNextHour {
        job.status = .waitingQuota
        job.nextTryAt = Self.topOfNextHour(after: now)
        return
      }
    }
    job.status = .waiting
    let jitter = policy.jitterSeconds * random()
    job.nextTryAt = now.addingTimeInterval(max(policy.wait(job.attempts).seconds + jitter, asked ?? 0))
  }

  static func topOfNextHour(after date: Date) -> Date {
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = TimeZone(identifier: "UTC")!
    let hour = calendar.dateInterval(of: .hour, for: date)!.start
    return hour.addingTimeInterval(3600)
  }
}

extension Duration {
  var seconds: Double {
    let (s, attos) = components
    return Double(s) + Double(attos) / 1e18
  }
}
