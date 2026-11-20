import Foundation
import HybridKit
import HybridKitTesting
import SignedLogic
import Testing
@testable import Signed_First

/// 19 Nov 2026: a cloud scope draft on a Pixel answered in keys of its own (changeOrderLines, material), because the
/// request carried no schema. The three JSON features read as text now send their shared schema as the response
/// schema (application/json), with no bounds the cloud refuses ("too many states") and the bounds kept as words.
@MainActor
struct CloudSchemaTests {
  func object(_ data: Data?) throws -> [String: Any] {
    let bytes = try #require(data)
    return try #require(JSONSerialization.jsonObject(with: bytes) as? [String: Any])
  }

  func keys(_ value: Any, _ found: inout Set<String>) {
    if let o = value as? [String: Any] { for (k, v) in o { found.insert(k); keys(v, &found) } }
    if let a = value as? [Any] { for v in a { keys(v, &found) } }
  }

  @Test func theThreeJsonFeaturesCarryTheirSchemaAndTheOthersNone() {
    let app = makeModel()
    for f in [Feature.scopeDraft, .secondReader, .clauseCards] {
      let s = app.ai.spec(f).answerSchema
      #expect(s != nil, "\(f)")
      #expect(s == CloudSchema.schema(f, shared: app.sharedURL), "\(f)")
    }
    for f in [Feature.clientLine, .clientSummary, .jobSummary] { #expect(app.ai.spec(f).answerSchema == nil, "\(f)") }
  }

  @Test func theDraftRequestTheBackendGetsCarriesTheSchema() async throws {
    let app = readyModel()
    app.remote.set("cloud_enabled", "true")
    app.config.markFetched()
    app.config.setUserCloudSwitch(true)
    app.saveAdult(true)
    app.setOffline(true)
    let o = try #require(app.makeDraft(job: app.jobs[0], ask: "add two pot lights in the hall"))
    let env = try #require(app.ai.scopeEnvelope(app.order(o.id)!))
    app.ai.enqueue(feature: .scopeDraft, envelope: env, orderId: o.id, jobId: o.jobId, state: .signal)
    app.fake!.push(.answer(fixtureJSON("model/scope_draft/e1.json")["raw"] as! String, source: .inCloud, model: "gemini-3.5-flash-lite"))
    app.fake!.push(.answer("{\"missed\": []}", source: .inCloud, model: "gemini-3.5-flash-lite"))
    app.setOffline(false)
    await app.ai.runQueue()
    for _ in 0..<100 where app.order(o.id)?.lines.isEmpty != false { try? await Task.sleep(for: .milliseconds(20)) }
    let draft = try #require(app.fake!.requests.first)
    #expect(draft.answerSchema == CloudSchema.schema(.scopeDraft, shared: app.sharedURL))
  }

  @Test func theScopeDraftWireIsJsonInTheSchemaShapeWithNoBounds() throws {
    let schema = CloudSchema.schema(.scopeDraft, shared: makeModel().sharedURL)
    let wire = try object(CloudSchema.wire(schema))
    #expect(wire["responseMimeType"] as? String == "application/json")
    let root = try #require(wire["responseSchema"] as? [String: Any])
    let lines = try #require((root["properties"] as? [String: Any])?["lines"] as? [String: Any])
    let item = try #require(lines["items"] as? [String: Any])
    #expect(Set(item["required"] as? [String] ?? []) == ["work", "source", "trade", "qty", "unit", "credit", "materials"])
    var found = Set<String>()
    keys(root, &found)
    for bound in ["maxItems", "minItems", "minimum", "maximum"] { #expect(!found.contains(bound), "\(bound)") }
    let props = try #require(item["properties"] as? [String: Any])
    #expect((props["work"] as? [String: Any])?["description"] as? String == "the work in a few plain words; at most 120 characters")
    #expect((props["qty"] as? [String: Any])?["description"] as? String == "more than 0; at most 9999")
    #expect((props["trade"] as? [String: Any])?["enum"] as? [String] != nil)
    #expect((lines["description"] as? String)?.contains("at most 6 items") == true)
  }

  @Test func noSchemaSendsNoConfig() throws {
    #expect(try CloudSchema.wire(nil) == nil)
  }

  @Test func aSchemaTheConverterCannotSendIsRefused() throws {
    let bad = [#"{"$ref":"x.json"}"#, #"{"type":"array","items":{"type":"string"}}"#,
               #"{"type":"object","properties":{"n":{"enum":[1,2]}}}"#]
    for json in bad { #expect(throws: (any Error).self, "\(json)") { _ = try CloudSchema.wire(try JSONValue(json: json)) } }
  }

  /// For the live proof (hybrid-kit tools/cloud_schema_proof.mjs): writes each feature's config when CLOUD_SCHEMA_OUT is set.
  @Test func writesTheWireForTheLiveProof() throws {
    guard let out = ProcessInfo.processInfo.environment["CLOUD_SCHEMA_OUT"] else { return }
    let shared = makeModel().sharedURL
    for (f, name) in CloudSchema.files {
      try #require(try CloudSchema.wire(CloudSchema.schema(f, shared: shared))).write(to: URL(fileURLWithPath: out).appending(path: "\(name).config.json"))
    }
  }
}
