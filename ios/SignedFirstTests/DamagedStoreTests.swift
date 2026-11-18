import Foundation
import HybridKit
import Testing
@testable import Signed_First

/// A damaged or unreadable local file must never be written over (lane B found Android started empty and the next
/// save wrote the empty workspace over every record). The store keeps the load error and writes nothing until the
/// file reads; Delete my data may still clear it.
@MainActor
struct DamagedStoreTests {
  func planted(_ bytes: String) throws -> (URL, URL) {
    let folder = FileManager.default.temporaryDirectory.appending(path: "damaged-\(UUID().uuidString)")
    try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    let file = folder.appending(path: "store.json")
    try Data(bytes.utf8).write(to: file)
    return (folder, file)
  }

  @Test(arguments: ["{\"job/1\": {\"name\": \"Whit", "not json at all", "[1, 2, 3]"])
  func aDamagedFileIsKeptAndNothingIsWrittenOverIt(_ bytes: String) throws {
    let (folder, file) = try planted(bytes)
    let store = LocalStore(file: "store.json", folder: folder, guards: [:])
    #expect(store.loadError != nil, "the load error is kept")
    #expect(throws: (any Error).self) { try store.put([("note", "n1", ["text": "new"])]) }
    #expect(throws: (any Error).self) { try store.remove([("job", "1")]) }
    #expect(String(decoding: try Data(contentsOf: file), as: UTF8.self) == bytes, "the damaged file is untouched")
    let copy = file.appendingPathExtension("damaged")
    #expect(String(decoding: (try? Data(contentsOf: copy)) ?? Data(), as: UTF8.self) == bytes, "a copy of the damaged file is kept beside it")
  }

  @Test func aGoodFileLoadsAndSaves() throws {
    let (folder, _) = try planted("{}")
    let store = LocalStore(file: "store.json", folder: folder, guards: [:])
    #expect(store.loadError == nil)
    try store.put([("note", "n1", ["text": "new"])])
  }

  @Test func noFileYetIsAnEmptyStoreThatSaves() throws {
    let folder = FileManager.default.temporaryDirectory.appending(path: "none-\(UUID().uuidString)")
    let store = LocalStore(file: "store.json", folder: folder, guards: [:])
    #expect(store.loadError == nil)
    try store.put([("note", "n1", ["text": "new"])])
  }
}
