import Testing
@testable import SignedLogic

struct ClientNoteTests {
  let checks = Checks(schema: FileSchema(), rules: rules)

  @Test func refusesDeviceClientSentenceWithSpelledOutQuantity() {
    let checked = checks.intro("We will add two pot lights in the hall.", works: ["Add two pot lights in the hall"])
    #expect(!checked.ok, "The device sentence must be refused even when the work label includes the quantity.")
  }

  @Test(arguments: [
    "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve",
    "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen", "TWENTY", "Dozen", "2", "٢",
  ])
  func refusesQuantitiesInGroundedClientSentences(_ quantity: String) {
    let work = "Install \(quantity) pot lights"
    #expect(!checks.intro("We will install \(quantity) pot lights.", works: [work]).ok)
  }

  @Test func acceptsNumberFreeClientSentence() {
    #expect(checks.intro("We will install the stone tiles.", works: ["Install two stone tiles"]).ok)
  }
}
