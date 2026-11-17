import Foundation
import Network

/// "Is there signal" from the system's network path, for the router and the queue. `onChange` fires on the
/// monitor's own queue when the signal comes or goes, so the app can run the cloud queue.
public final class PathSignal: SignalSource, @unchecked Sendable {
  private let monitor = NWPathMonitor()
  private let lock = NSLock()
  private var online = true
  public var onChange: (@Sendable (Bool) -> Void)?

  public init() {
    monitor.pathUpdateHandler = { [weak self] path in
      guard let self else { return }
      let now = path.status == .satisfied
      let changed = self.lock.withLock {
        defer { self.online = now }
        return self.online != now
      }
      if changed { self.onChange?(now) }
    }
    monitor.start(queue: DispatchQueue(label: "hybridkit.signal"))
  }

  deinit { monitor.cancel() }

  public var isOnline: Bool { lock.withLock { online } }
}
