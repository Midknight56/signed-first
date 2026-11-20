import Foundation

/// How Link Google ended (Android `LinkOutcome`).
enum LinkOutcome: Equatable {
  case linked(email: String?)
  /// That Google account already has its own sign in: this device keeps its own (account.used).
  case inUse
  case cancelled
  case failed

  /// The line under Link Google: the sign in did not finish, or did not work. Nil when the screen says it another way.
  var lineKey: String? {
    switch self {
    case .cancelled: "account.cancelled"
    case .failed: "account.error"
    case .linked, .inUse: nil
    }
  }
}

/// The Google sign in (GoogleLink.swift on Firebase, a fake in tests).
protocol GoogleLinker: AnyObject {
  /// Shows the Google picker and links the answer to the sign in in use.
  func link() async -> LinkOutcome
}

/// Spec 3.19 Link Google (web `more.tsx`, Android `data/LinkGoogle.kt`): link_google_start, then link_google_done.
extension AppModel {
  func linkGoogle() async -> LinkOutcome {
    let span = begin("link_google")
    let r = await linker?.link() ?? .failed
    switch r {
    case let .linked(email):
      linkedEmail = email ?? linkedEmail
      span.end("success")
    case .cancelled: span.end("cancelled")
    case .inUse, .failed: span.end("failed")
    }
    return r
  }
}
