import Foundation

/// A race against real time that returns at the limit even when the work ignores cancellation. The work is cancelled
/// and its late result dropped.
enum Deadline {
  private final class Once<T>: @unchecked Sendable {
    private let lock = NSLock()
    private var continuation: CheckedContinuation<UncheckedBox<T>?, Never>?
    init(_ c: CheckedContinuation<UncheckedBox<T>?, Never>) { continuation = c }
    func finish(_ value: UncheckedBox<T>?) {
      let c = lock.withLock { () -> CheckedContinuation<UncheckedBox<T>?, Never>? in defer { continuation = nil }; return continuation }
      c?.resume(returning: value)
    }
  }

  /// The work's value, or nil when the limit came first.
  static func race<T>(
    _ limit: Duration,
    sleep: @escaping @Sendable (Duration) async throws -> Void = { try await Task.sleep(for: $0) },
    _ work: @escaping @Sendable () async -> T
  ) async -> T? {
    var tasks: [Task<Void, Never>] = []
    let value: UncheckedBox<T>? = await withCheckedContinuation { c in
      let once = Once<T>(c)
      let worker = Task { let v = await work(); once.finish(UncheckedBox(value: v)) }
      let timer = Task {
        try? await sleep(limit)
        once.finish(nil)
      }
      tasks = [worker, timer]
    }
    for t in tasks { t.cancel() }
    return value?.value
  }

  /// The same for throwing work: its error is thrown, the limit throws a timeout.
  static func run<T>(_ limit: Duration, _ work: @escaping @Sendable () async throws -> T) async throws -> T {
    let out = await race(limit) { () -> Result<UncheckedBox<T>, Error> in
      do { return .success(UncheckedBox(value: try await work())) } catch { return .failure(error) }
    }
    guard let out else { throw HybridError(.timeout) }
    return try out.get().value
  }
}
