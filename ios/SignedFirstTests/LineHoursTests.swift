import Testing
@testable import Signed_First

/// Line edit time (spec 3.9, web draft.tsx line edit): an hours stepper and a minutes stepper of 0 to 59, one minute a
/// step. A time from the price book shows as it is, so one tap on hours never rounds 47 minutes down to 45.
struct LineHoursTests {
  @Test func aTimeSplitsIntoHoursAndExactMinutes() {
    #expect(LineEditScreen.split(107) == (1, 47))
    #expect(LineEditScreen.split(0) == (0, 0))
    #expect(LineEditScreen.split(6000) == (100, 0))
  }

  @Test func theMinutesStepperRunsFrom0To59() {
    #expect(LineEditScreen.minuteRange == 0...59)
  }
}
