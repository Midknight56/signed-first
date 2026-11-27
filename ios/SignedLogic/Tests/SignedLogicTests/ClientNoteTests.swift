import Testing
@testable import SignedLogic

struct ClientNoteTests {
  let checks = Checks(schema: FileSchema(), rules: rules)

  @Test func acceptsDeviceClientSentenceWithGroundedSpelledOutQuantity() {
    let checked = checks.intro("We will add two pot lights in the hall.", works: ["Add two pot lights in the hall"])
    #expect(checked.ok)
  }

  @Test(arguments: [
    "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve",
    "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen", "TWENTY", "Dozen", "2", "٢",
  ])
  func refusesQuantitiesAbsentFromTheWork(_ quantity: String) {
    let work = "Install pot lights"
    #expect(!checks.intro("We will install \(quantity) pot lights.", works: [work]).ok)
  }

  @Test func refusesDigitsEvenWhenTheWorkContainsThem() {
    #expect(!checks.intro("We will install 2 pot lights.", works: ["Install 2 pot lights"]).ok)
  }

  @Test func acceptsNumberFreeClientSentence() {
    #expect(checks.intro("We will install the stone tiles.", works: ["Install two stone tiles"]).ok)
  }
}
