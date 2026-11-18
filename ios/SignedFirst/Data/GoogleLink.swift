import FirebaseAuth
import FirebaseCore
import Foundation
import GoogleSignIn
import HybridKitFirebase
import UIKit

/// The Google picker comes back to the app on the config's REVERSED_CLIENT_ID (tools/google-url-scheme.sh).
enum GoogleSignInReturn {
  static func handle(_ url: URL) { _ = GIDSignIn.sharedInstance.handle(url) }
}

/// Link Google on Firebase, as the Android kit's `linkGoogle`: the Google picker gives an ID token, which is linked to
/// the sign in in use. When that Google account already has its own sign in, this device keeps its own.
final class FirebaseGoogleLinker: GoogleLinker {
  func link() async -> LinkOutcome {
    guard let clientID = FirebaseApp.app()?.options.clientID, let top = Self.topController() else { return .failed }
    GIDSignIn.sharedInstance.configuration = GIDConfiguration(clientID: clientID)
    let result: GIDSignInResult
    do {
      result = try await GIDSignIn.sharedInstance.signIn(withPresenting: top)
    } catch {
      return (error as NSError).code == GIDSignInError.canceled.rawValue ? .cancelled : .failed
    }
    guard let idToken = result.user.idToken?.tokenString else { return .failed }
    let credential = GoogleAuthProvider.credential(withIDToken: idToken, accessToken: result.user.accessToken.tokenString)
    if Auth.auth().currentUser == nil { _ = await FirebaseBase.signInQuietly() }
    guard let user = Auth.auth().currentUser else { return .failed }
    do {
      _ = try await user.link(with: credential)
      return .linked(email: result.user.profile?.email)
    } catch {
      return (error as NSError).code == AuthErrorCode.credentialAlreadyInUse.rawValue ? .inUse : .failed
    }
  }

  private static func topController() -> UIViewController? {
    let scene = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first
    var top = scene?.keyWindow?.rootViewController
    while let next = top?.presentedViewController { top = next }
    return top
  }
}
