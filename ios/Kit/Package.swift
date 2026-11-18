// swift-tools-version:6.1
import PackageDescription

let package = Package(
  name: "HybridKit",
  platforms: [.iOS("26.0"), .macOS("26.0")],
  products: [
    .library(name: "HybridKit", targets: ["HybridKit"]),
    .library(name: "HybridKitFirebase", targets: ["HybridKitFirebase"]),
    .library(name: "HybridKitTesting", targets: ["HybridKitTesting"]),
  ],
  dependencies: [
    // Exactly 12.19.3: 13.0.0 removed HybridModel and the on device session types.
    .package(url: "https://github.com/firebase/firebase-ios-sdk", exact: "12.19.3"),
  ],
  targets: [
    .target(name: "HybridKit"),
    .target(
      name: "HybridKitFirebase",
      dependencies: [
        "HybridKit",
        .product(name: "FirebaseAILogic", package: "firebase-ios-sdk"),
        .product(name: "FirebaseAppCheck", package: "firebase-ios-sdk"),
        .product(name: "FirebaseAuth", package: "firebase-ios-sdk"),
        .product(name: "FirebaseCore", package: "firebase-ios-sdk"),
        .product(name: "FirebaseFirestore", package: "firebase-ios-sdk"),
        .product(name: "FirebaseInstallations", package: "firebase-ios-sdk"),
        .product(name: "FirebaseRemoteConfig", package: "firebase-ios-sdk"),
      ]
    ),
    .target(name: "HybridKitTesting", dependencies: ["HybridKit"]),
  ]
)
