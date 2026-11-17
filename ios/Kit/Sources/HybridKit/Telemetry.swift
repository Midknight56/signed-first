import Foundation

/// A telemetry parameter. Only enum words and whole numbers are allowed, so no event can carry typed text, a name,
/// an amount or an id (SPEC-SIGNED-FIRST 4.9).
public enum TelemetryValue: Sendable, Equatable, Codable {
  case word(String)
  case number(Int)

  public init<E: RawRepresentable>(_ value: E) where E.RawValue == String { self = .word(value.rawValue) }
  public init(_ value: Int) { self = .number(value) }
  public init(_ value: Bool) { self = .word(value ? "true" : "false") }
}

/// One logged event.
public struct TelemetryEvent: Sendable, Equatable, Codable {
  public var name: String
  public var params: [String: TelemetryValue]
  public var at: Date
}

/// Where events go besides the ring. The app adds Google Analytics for Firebase when Remote Config allows it.
public protocol TelemetrySink: Sendable {
  func log(_ event: TelemetryEvent)
}

/// `Telemetry.log(name, params)` with a ring of the last 500 events kept only on the device.
public final class Telemetry: @unchecked Sendable {
  public static let ringSize = 500

  /// Time buckets for `ms_bucket`: `lt2s`, `2to10s`, `10to30s`, `gt30s`.
  public static func msBucket(_ milliseconds: Int) -> TelemetryValue {
    switch milliseconds {
    case ..<2000: .word("lt2s")
    case ..<10000: .word("2to10s")
    case ..<30000: .word("10to30s")
    default: .word("gt30s")
    }
  }

  private let lock = NSLock()
  private var events: [TelemetryEvent] = []
  private var sinks: [any TelemetrySink]
  private let clock: any Clock

  public init(sinks: [any TelemetrySink] = [], clock: any Clock = SystemClock()) {
    self.sinks = sinks
    self.clock = clock
  }

  public func add(_ sink: any TelemetrySink) {
    lock.withLock { sinks.append(sink) }
  }

  public func log(_ name: String, _ params: [String: TelemetryValue] = [:]) {
    let event = TelemetryEvent(name: name, params: params, at: clock.now())
    let targets: [any TelemetrySink] = lock.withLock {
      events.append(event)
      if events.count > Self.ringSize { events.removeFirst(events.count - Self.ringSize) }
      return sinks
    }
    for sink in targets { sink.log(event) }
  }

  /// The ring, oldest first. Counted in About; shown nowhere else.
  public var ring: [TelemetryEvent] { lock.withLock { events } }

  public func clear() {
    lock.withLock { events.removeAll() }
  }
}
