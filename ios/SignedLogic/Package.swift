// swift-tools-version: 6.1
import PackageDescription

// The code only logic of spec section 6, in Swift. No Firebase and no UI here, so `swift test` runs it on the Mac
// against the same `shared/fixtures` as the web and Android.
let package = Package(
  name: "SignedLogic",
  platforms: [.iOS("26.0"), .macOS("26.0")],
  products: [.library(name: "SignedLogic", targets: ["SignedLogic"])],
  targets: [
    .target(name: "SignedLogic"),
    .testTarget(name: "SignedLogicTests", dependencies: ["SignedLogic"]),
  ]
)
