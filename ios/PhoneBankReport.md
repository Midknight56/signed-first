# Signed First phone bank port

The iOS device replay uses the bank’s web expectations for all 131 cases. The saved answers go through the app’s device text path for contact fields, scope drafts, clause cards, client introductions, and job summaries. The replay skips the case list when the bank is absent.

## Red tests and fixes

Line numbers are from the saved failing runs. The failing assertions are collected in [red-assertions.log](.phone-bank-results/red-assertions.log).

| Rule | Red test and failing line | Fix files |
|---|---|---|
| An explicitly denied phone or email stays blank. | `deniedPhoneStaysBlank` at `PhoneBankRuleTests.swift:18`. The denied number was kept. | `Checks.swift`, `ReadRepairs.swift` |
| A billing address stays out of the job address. Only a separately identified job site can be kept. | `billingAddressStaysOutOfJobAddress` at `PhoneBankRuleTests.swift:25`. The whole billing and job string was kept. | `Checks.swift`, `ReadRepairs.swift` |
| TBD and N/A names stay blank. | `tbdNameStaysBlank` at `PhoneBankRuleTests.swift:32` and `notApplicableNameStaysBlank` at line 39. Both placeholders were kept. | `Checks.swift`, `ReadRepairs.swift` |
| A job summary introduction never claims finality. | `finalLanguageIsRefused` at `PhoneBankRuleTests.swift:46`. The final-agreement claim passed. | `Checks.swift`, `ReadRepairs.swift`, `AIService.swift` |
| A job summary can claim agreement, approval, acceptance, or authorisation when every change is signed. | `agreementRequiresEveryChangeSigned` at `PhoneBankRuleTests.swift:53`. The agreement claim passed without all changes signed. The replay covers signed-only and mixed jobs. | `Checks.swift`, `ReadRepairs.swift`, `AIService.swift` |
| A job summary introduction cannot claim billing or completed work. | `finishedWorkClaimIsRefused` at `PhoneBankRuleTests.swift:60`. The repaired-work claim passed. | `Checks.swift`, `ReadRepairs.swift` |
| A job summary displays numbered changes and the work within each change in order. | `jobSummaryKeepsChangeAndWorkOrder` at `PhoneBankRuleTests.swift:203`. The work list had a semicolon where the bank expected a comma. | `AIService.swift` |
| A credit stays tied to its own work, stated count and unit, and trade. The check refuses moved, ambiguous, duplicate, or incompatible credit. | `creditStaysOnGrabBar` at `PhoneBankRuleTests.swift:67` and `movedCreditAndWrongTradeAreRefused` at line 74. A valid credit was lost and incompatible rows survived. | `Checks.swift`, `ReadRepairs.swift`, `Matcher.swift`, `Text.swift` |
| Wrong hour quantity stays blank while stated minutes are kept. A uniquely matched clause can supply the hours omitted from the short quote. | `wrongHourQuantityIsBlank` at `PhoneBankRuleTests.swift:82–83`. The proposed quantity survived and the stated 90 minutes were missing. | `Checks.swift`, `Hours.swift`, `ReadRepairs.swift` |
| An action-only material label is removed. | `actionWordIsNotAMaterial` at `PhoneBankRuleTests.swift:90`. Sellar was kept as a material. | `Checks.swift`, `Matcher.swift`, `Text.swift` |
| An unknown material count is left out and the material is named for follow-up. | `unknownMaterialCountIsNamed` at `PhoneBankRuleTests.swift:98–99`. The answer kept one screw and did not name it as left out. | `Checks.swift`, `Matcher.swift`, `Text.swift` |
| Clause cards need support in the quote. Drop bare amounts, missing pages, optional wording, discussion, and quotes that cut out an exception. | `bareAmountIsNotAClauseCard` at `PhoneBankRuleTests.swift:106`, `clauseCardCannotOmitException` at line 113, `optionalClauseIsLeftOut` at line 120, and `discussionIsNotAClauseCard` at line 127. Unsupported cards survived. | `Checks.swift`, `ReadRepairs.swift`, `Text.swift` |
| Notice cards use the quoted notice period. Signing-before-work cards require signing and a time condition. Cost, time, and filing cards use the stated requirements. | `noticeUsesStatedDaysAndSignatureNeedsSigning` at `PhoneBankRuleTests.swift:171–172`. The written notice was misclassified, seven days were missing, and approval stayed as a signature card. The replay covers combined cost, time, and filing requirements. | `Checks.swift`, `ReadRepairs.swift`, `Matcher.swift`, `Text.swift` |
| A client introduction preserves exclusions and avoids promising excluded work or presenting placeholders as work. | `introKeepsExclusions` at `PhoneBankRuleTests.swift:134`, `introDoesNotPromiseExcludedWork` at line 141, and `introDoesNotPresentPlaceholdersAsWork` at line 148. Each unsupported sentence passed. | `Checks.swift`, `ReadRepairs.swift` |
| A client introduction joins matching work in order, rejects repetitions and dangling conjunctions, and permits recorded action spelling repairs in context. | `introJoinsWorkInOrder` at `PhoneBankRuleTests.swift:156`, `introRepairsRecordedActionSpelling` at line 163, `introRefusesRepeatedWork` at line 177, and `introRefusesDanglingConjunction` at line 182. | `Checks.swift`, `ReadRepairs.swift`, `Text.swift` |
| Grounded spelled-out words can appear in a client introduction, including a count present in the work. | `replaysDeviceAnswer` for `client_summary-new-04` at `PhoneReplayBankTests.swift:51`. The grounded introduction fell back to app text. | `Checks.swift`, `ClientNoteTests.swift` |
| The device text path reads labeled contact replies and reports the fields it leaves blank. | `replaysDeviceAnswer` for `client_line-01` at `PhoneReplayBankTests.swift:51`. A labeled reply that should fill all fields filled none. | `Checks.swift`, `AIService.swift` |
| An empty scope reply saves the dropped work without applying time-only rows. A job with no signed changes gets the app’s zero-change summary. | `replaysDeviceAnswer` for `scope_draft-10` and `job_summary-10` at `PhoneReplayBankTests.swift:49`. The first saved a time-only entry, and the second returned no summary. | `AIService.swift` |

`Rules.swift` loads the shared repair table. `ReadRepairs.swift` supplies defaults for rules missing in the main bundle. `PhoneBankRuleTests.swift` keeps recorded regression cases runnable with either shared version. `PhoneReplayBankTests.swift` runs the complete bank when present, and `ParityCountTests.swift` registers the fixture.

## Verification

| Shared version | Logic tests passed | Logic tests failed | App tests passed | App tests failed | Bank cases passed | Bank cases failed |
|---|---:|---:|---:|---:|---:|---:|
| PC `3b3fec2` | 75 | 0 | 233 | 0 | 131 | 0 |
| Main `c14f471` | 75 | 0 | 232 | 0 | 0 | 0 |

The main app run skipped one parameterized test because the bank file is absent. The PC app total includes the parameterized replay as one test. All 131 individual bank cases matched, so there are no bank bugs to report. Every requested rule was carried over.

The main shared files were restored and verified in the worktree and the app bundle. The specified simulator was shut down after the last run.
