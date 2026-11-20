import Foundation
import HybridKit
import HybridKitFirebase

/// The answer shape the cloud gets for the JSON features read as text (scope_draft, second_reader, clause_cards):
/// the shared schema file, sent as the request's response schema (Android FirebaseEngine.cloudConfig).
enum CloudSchema {
  static let files: [Feature: String] = [.scopeDraft: "scope-draft", .secondReader: "second-reader", .clauseCards: "clause-cards"]

  static func schema(_ feature: Feature, shared: URL) -> JSONValue? {
    files[feature].flatMap { try? JSONValue(data: Data(contentsOf: shared.appending(path: "schemas/\($0).schema.json"))) }
  }

  /// The generation config a cloud request carries for this schema, as the JSON the SDK sends. Nil with no schema.
  static func wire(_ schema: JSONValue?) throws -> Data? {
    try FirebaseBackend.cloudConfig(ModelRequest(prompt: "", route: .cloud("m"), answerSchema: schema)).map { try JSONEncoder().encode($0) }
  }
}
