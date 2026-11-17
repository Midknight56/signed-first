import Foundation
import SignedLogic
import Testing

struct PromptTests {
  let prompts = try! Prompts(shared: sharedURL)
  let w1 = fixture("workspace.w1.json")
  let trades = ["carpentry", "electrical", "plumbing", "drywall", "flooring", "demolition"]
  let features: [PromptFeature] = [.scope_draft, .scope_draft_tools, .client_summary, .second_reader, .clause_cards, .job_summary]

  @Test func noPromptHoldsAPersonalDetail() {
    let job = w1["job"] as! Row
    let biz = w1["business"] as! Row
    let ctx = ScrubContext(clientName: job["clientName"] as? String, siteAddress: job["siteAddress"] as? String,
                           clientContact: job["clientContact"] as? String, businessName: biz["businessName"] as? String)
    let personal = "Dana Whitfield at 14 Birch Lane, call 902 555 0143 or dana@example.com: Tall Thistle will add two pot lights"
    let facts = PromptFacts(ask: Scrub.scrub(personal, ctx), trades: trades, works: [Scrub.scrub("Install pot lights for Dana", ctx)],
                            lineRows: [(work: "Install pot lights", source: "add two pot lights")],
                            clause: Scrub.scrub("The Owner Dana Whitfield must sign. xxxxxxxxxx", ctx), line: "ignored")
    for f in features {
      let p = prompts.build(f, facts)
      for bad in ["Dana", "Whitfield", "902 555 0143", "example.com", "Birch", "strokes", "Tall Thistle"] {
        #expect(!p.text.contains(bad), "\(f) holds \(bad)")
      }
      #expect(!p.text.contains("{{"), "\(f) has an empty field")
      #expect(p.text == p.instructions + p.input)
    }
  }

  @Test func eachPromptStaysUnder3000EstimatedTokensAtTheLargestInputs() {
    let big = PromptFacts(ask: String(repeating: "a", count: 600), trades: trades,
                          works: Array(repeating: String(repeating: "w", count: 120), count: 20),
                          lineRows: Array(repeating: (work: String(repeating: "w", count: 120), source: String(repeating: "s", count: 200)), count: 12),
                          clause: String(repeating: "c", count: 6000), line: String(repeating: "l", count: 200))
    for f in features { #expect(Prompts.estimateTokens(prompts.build(f, big).text) < 3000, "\(f)") }
  }

  @Test func clientLineTakesTheRawLine() {
    #expect(prompts.build(.client_line, PromptFacts(line: "ignored")).text.contains("\"\"\"ignored\"\"\""))
  }

  @Test func anEnvelopeCountsItsBytesAndRefusesAFeatureThatStaysOnTheDevice() throws {
    let p = prompts.build(.scope_draft, PromptFacts(ask: "add two pot lights in the hall", trades: ["electrical"]))
    let e = try prompts.envelope(p, models: ["gemini-3.5-flash-lite", "gemini-4-hydrogen"], targetRevision: 3)
    #expect(e.bytes == p.text.utf8.count)
    #expect(e.outputSchemaId == "scope-draft.schema.json")
    #expect(throws: (any Error).self) { try prompts.envelope(prompts.build(.client_line, PromptFacts(line: "x")), models: ["gemini-4-hydrogen"], targetRevision: 0) }
  }
}
