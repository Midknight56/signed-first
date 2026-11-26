import HybridKit

enum OrderSchema {
  /// Older bundles still use the original order schema. Give their drafts the same quantity rule as newer bundles.
  /// Keep the original line definition for finished orders and signed evidence.
  static func withDraftQuantityRule(_ guardrail: SchemaGuard) -> SchemaGuard {
    guard var root = guardrail.schema.objectValue,
          var definitions = root["$defs"]?.objectValue, definitions["draftLine"] == nil,
          var draftLine = definitions["line"]?.objectValue,
          var fields = draftLine["properties"]?.objectValue,
          let quantity = fields["qtyMilli"],
          var needs = fields["needs"]?.objectValue, let legacyNeed = needs["items"],
          var properties = root["properties"]?.objectValue, var lines = properties["lines"]?.objectValue,
          var conditions = root["allOf"]?.arrayValue else { return guardrail }

    let zero: JSONValue = .object(["const": .number(0)])
    let qtyNeed: JSONValue = .object(["const": .string("qty")])
    fields["qtyMilli"] = .object(["anyOf": .array([quantity, zero])])
    needs["items"] = .object(["anyOf": .array([legacyNeed, qtyNeed])])
    fields["needs"] = .object(needs)
    draftLine["properties"] = .object(fields)
    draftLine["if"] = .object(["properties": .object(["qtyMilli": zero])])
    let withoutQty: JSONValue = .object(["type": .string("array"), "items": .object(["not": qtyNeed])])
    draftLine["then"] = .object(["properties": .object(["needs": .object(["not": withoutQty])])])
    draftLine["else"] = .object(["properties": .object(["needs": .object(["items": legacyNeed])])])
    definitions["draftLine"] = .object(draftLine)
    root["$defs"] = .object(definitions)

    lines["items"] = .object(["$ref": .string("#/$defs/draftLine")])
    properties["lines"] = .object(lines)
    root["properties"] = .object(properties)
    conditions.append(.object([
      "if": .object(["properties": .object(["status": .object(["enum": .array([.string("signed"), .string("declined"), .string("void")])])])]),
      "then": .object(["properties": .object(["lines": .object(["items": .object(["$ref": .string("#/$defs/line")])])])]),
    ]))
    root["allOf"] = .array(conditions)
    return SchemaGuard(schema: .object(root), resolve: guardrail.resolve)
  }
}
