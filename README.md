# Signed First

Price a change on a renovation job, get it signed on the glass before the work starts, and keep a running job total. Works with no signal.

## Judging criteria at a glance

Signed First is a hybrid AI app for renovation contractors, built with Firebase AI Logic. Gemini Nano drafts on the
device in Chrome and on Android, Apple Foundation Models draft on iPhone, and Gemini models in the cloud draft when the
device has no model. A second cloud model checks the draft after you approve the check.

**Technological Implementation:** "How well is the project built, and how effectively does it use Firebase AI Logic hybrid inference as part of the solution?"
Signed First turns a client's spoken extra into a priced, signed change order on the job site. Every model call goes
through Firebase AI Logic, and each feature has its own mode and reason, the same on web, Android and iPhone.
The draft of the extra runs PREFER_ON_DEVICE, because it has to work in a basement. The client's contact line and the
client note run ONLY_ON_DEVICE. Saved client contact details can sync with the job to your cloud account.
The second reader runs ONLY_IN_CLOUD, because it
is a different model checking the first one. The contract clause cards and the job summary run PREFER_IN_CLOUD. On
iPhone the device model calls our own `price_line` function once for each piece of work, and code prices it. Each
answer shows which side wrote it, read from the SDK's own `inferenceSource` on web and Android and `modelVersion` on
iPhone. If the SDK does not say which side answered, the chip says "Source not reported" and never guesses. A draft that runs too long on the device, or comes back in the wrong shape, is tried once more on the same
side before the app moves on. Plain code checks every answer
against the schema and against the contractor's own words, and code writes every money line the client signs. App
Check guards every cloud call: on 18 Nov a call with no token got HTTP 401 and a call with a token got HTTP 200. Sign
in is quiet and anonymous, model names live in Remote Config, and Cloud Firestore keeps the job with no signal. Proof:
the same note priced at Total +$372.60 with Days added 1 in the cloud, and on the device with the network off. 35 of
35 Firestore rules tests pass, and 22 of them fail against a rules file that allows everything; 479 web, 500 Android
and 42 browser tests pass.

**Design:** "Does the project deliver a complete, coherent product experience, not just a technical proof of concept?"
It is a finished tool for one job. Type the ask, read the price card, check the details, hand the phone to the
client, sign, share the PDF. Around that: a price book, business rates, jobs with their extras, a contract clause, a
ledger of each model call and which side answered, model status, a "What goes up" page that shows the exact words
sent to the cloud, account linking, and Delete my data. A ready workspace loads a price book and one job so a judge
can start at once. An outside judge walk followed the testing steps word for word and passed all 8: the first price
came back in 14.1 seconds, and the signed change order downloaded as a real PDF.

**Potential Impact:** "Does the project make a credible, specific case for solving a real problem for a real audience, and does the solution address it based on what's demonstrated?"
Unsigned extras are where contractors lose money. In a Procore survey of over 500 specialty contractors in the United
States, Canada, the United Kingdom, Australia and New Zealand, "Approximately 30 percent of project revenue is lost
because of change orders that go unbilled and unpaid" ([Procore](https://www.procore.com/blog/exploring-the-top-three-issues-for-specialty-contractors-protecting-profits-managing-labor-and-technology-usage), 14 Oct 2022). A study commissioned by Clearstory with
Dodge Construction Network found that "97% of specialty trade contractors sometimes begin work before a change order
is officially approved" ([Clearstory](https://www.clearstory.build/construction-blog/2026-sc-change-order-report), 17 Jun 2026). Those surveys cover commercial trades, not home renovators. The
same habit hurts a small renovation crew more, because the extra is agreed out loud on site and argued about at the
final invoice. Signed First gets it priced and signed before the work starts, with no signal.

**Quality of the Idea:** "Is this a creative, non-obvious use of Firebase AI Logic, and does the team show genuine understanding of the problem space?"
Most hybrid apps pick the device for privacy. Here the device is picked because the cloud is not in the room when the
price has to be agreed. The model never sets a price or an hour. It only turns the contractor's words into lines.
The contractor's own price book supplies the hours and costs, and code does the sums. The cloud is the back office:
when signal returns it reads the ask a second time and says "Also asked" if the draft missed something, and it reads
the change clause in the contractor's own contract into cards beside each extra.

## Build it

Open PowerShell in the app checkout. Keep the filled web and Android settings files out of Git.

### Web

Copy `.env.example` to `.env.local` in the app root. Fill in the Firebase project and App Check settings.
Install the web dependencies and build. The web build is written to `web/dist`.

```powershell
npm --prefix web ci
npm --prefix web run build
```

Install Chromium for Playwright, then run the web unit and browser tests.

```powershell
npm --prefix web exec -- playwright install chromium
npm --prefix web test
npm --prefix web run e2e
```

To test the Firestore access rules, install the Firebase CLI and use Java 21 or newer in the test terminal.
The command starts a local Firestore emulator.

```powershell
npm run rules
```

### Android

Install JDK 17 and the Android SDK for API 37. Point `JAVA_HOME` at JDK 17 and set `ANDROID_HOME` to the Android SDK
location, or set `sdk.dir` in `android/local.properties` for the SDK location.
Put the Firebase Android settings file at `android/app/google-services.json`.

Build the debug app and run its unit tests. The app package is written to
`android/app/build/outputs/apk/debug/app-debug.apk`.

```powershell
Push-Location android
.\gradlew.bat --no-daemon :app:assembleDebug :app:testDebugUnitTest
Pop-Location
```

### iPhone

You need a Mac with Xcode (built and tested with Xcode 27.2) and XcodeGen (`brew install xcodegen`). The Xcode
project is not in the repo. XcodeGen makes it from `ios/project.yml`. The app needs iOS 26.0 or newer.

Firebase config: the real `GoogleService-Info.plist` is never in the repo. Copy the example, then fill it from your
own Firebase project (Project settings, Your apps, an iOS app with the bundle id `com.midknightltd.signedfirst`):

```sh
cp ios/Config/GoogleService-Info.example.plist ios/Config/GoogleService-Info.plist
```

A build step copies that file into the built app. Without it the app still builds and opens, but Firebase does not
start, so no model answers and the app shows that no model is ready.

Make the project, then run the tests on a simulator:

```sh
cd ios
xcodegen
xcodebuild test -project SignedFirst.xcodeproj -scheme SignedFirst -destination 'platform=iOS Simulator,name=iPhone 17'
```

To run it, open `ios/SignedFirst.xcodeproj` in Xcode, pick the `SignedFirst` scheme and an iPhone simulator, and press Run. The
on device model is Apple Foundation Models, so on device answers need a device with Apple Intelligence turned on.
