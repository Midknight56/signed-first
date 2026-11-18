import Foundation

/// One anonymous sign in at a time. On Android 2 of 6 fresh installs made two users: the app kept one user's id and
/// the other's token, and every Firestore write was refused until a restart. A second caller waits for the first one,
/// then reads the signed in user again before it signs in. The same as android OneSignIn and web signInOnce.
public actor OneSignIn {
  private let currentUid: @Sendable () -> String?
  private let signIn: @Sendable () async throws -> String
  private var running: Task<String, Error>?

  public init(currentUid: @escaping @Sendable () -> String?, signIn: @escaping @Sendable () async throws -> String) {
    self.currentUid = currentUid
    self.signIn = signIn
  }

  public func uid() async throws -> String {
    while true {
      if let u = currentUid() { return u }
      let mine = running == nil
      let task = running ?? Task { try await signIn() }
      running = task
      let result = await task.result
      if running == task { running = nil }
      // The caller that started it gets its answer; a waiter reads the user again, and after a failure tries itself.
      if mine { return try result.get() }
      if case let .success(u) = result { return u }
    }
  }
}
