import Foundation
import HybridKit
import SwiftUI
#if DEBUG
import os
#endif

// Analytics events (spec B 4.9), as web track.ts and Android data/Track.kt: only names and parameters listed in
// shared/tables/events.json go out, every start has exactly one end, and every end carries its outcome. The ring
// stays on this device.

/// A started event: `end` logs `{name}_done` once with its outcome; later calls do nothing.
@MainActor
final class Span {
  private weak var app: AppModel?
  let name: String
  private(set) var open = true

  init(_ app: AppModel, _ name: String) {
    self.app = app
    self.name = name
  }

  func end(_ outcome: String, _ params: [String: TelemetryValue] = [:]) {
    guard open else { return }
    open = false
    var p = params
    p["outcome"] = .word(outcome)
    app?.log("\(name)_done", p)
  }
}

extension AppModel {
  /// Logs the event when events.json allows its name and every parameter; a refused event sends nothing.
  func log(_ name: String, _ params: [String: TelemetryValue] = [:]) {
    guard !eventsStopped else { return }
    guard events.allows(name, params) else {
      #if DEBUG
      os_log("event refused: %{public}@", name)
      #endif
      return
    }
    telemetry.log(name, params)
  }

  /// Logs `{name}_start` and returns the span that ends it.
  func begin(_ name: String) -> Span {
    log("\(name)_start")
    return Span(self, name)
  }

  /// A whole number for a count parameter, never above 999.
  static func count(_ n: Int) -> TelemetryValue { .number(min(max(n, 0), 999)) }

  /// Spec 4.9 time buckets.
  static func msBucket(since start: Date) -> TelemetryValue { Telemetry.msBucket(Int(Date().timeIntervalSince(start) * 1000)) }

  /// app_open, once at the start.
  func appOpened() {
    guard !appOpenLogged else { return }
    appOpenLogged = true
    log("app_open", ["platform": .word("ios"), "first_run": .word(firstRunDone ? "false" : "true")])
  }
}

/// The allowed events and parameters of `shared/tables/events.json`. An event or parameter that is not listed is
/// refused here, in release builds too, with no crash.
struct EventTable {
  private let table: [String: [String: Any]]

  init(url: URL) {
    let any = (try? JSONSerialization.jsonObject(with: Data(contentsOf: url))) as? [String: Any] ?? [:]
    table = any.compactMapValues { $0 as? [String: Any] }
  }

  var names: Set<String> { Set(table.keys) }

  func knows(_ name: String) -> Bool { table[name] != nil }

  func allows(_ name: String, _ params: [String: TelemetryValue]) -> Bool {
    guard let spec = table[name] else { return false }
    for (key, value) in params {
      guard let rule = spec[key] else { return false }
      switch (rule, value) {
      case let (allowed as [String], .word(w)): if !allowed.contains(w) { return false }
      case let (kind as String, .number): if kind != "int" { return false }
      default: return false
      }
    }
    return true
  }
}

/// A screen's event, as Android rememberSpan: `{name}_start` when the screen opens; it ends "cancelled" if the screen
/// closes first. The screen ends it with its real outcome through the binding.
struct TrackSpan: ViewModifier {
  @Environment(AppModel.self) private var app
  let name: String
  @Binding var span: Span?
  var on = true

  func body(content: Content) -> some View {
    content
      .onAppear { if on, span == nil { span = app.begin(name) } }
      .onDisappear { span?.end("cancelled") }
  }
}

/// A screen's one view event, logged once when it opens.
struct LogView: ViewModifier {
  @Environment(AppModel.self) private var app
  let name: String
  var params: [String: TelemetryValue] = [:]

  func body(content: Content) -> some View { content.onAppear { app.log(name, params) } }
}

extension View {
  func trackSpan(_ name: String, _ span: Binding<Span?>, on: Bool = true) -> some View { modifier(TrackSpan(name: name, span: span, on: on)) }
  func logView(_ name: String, _ params: [String: TelemetryValue] = [:]) -> some View { modifier(LogView(name: name, params: params)) }
}
