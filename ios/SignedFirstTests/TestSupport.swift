import Foundation
import HybridKit
import HybridKitTesting
import SignedLogic
@testable import Signed_First

/// The `shared/` folder inside the app bundle (the same files the web and Android read).
let sharedBundle = Bundle.main.url(forResource: "shared", withExtension: nil)!

func fixtureJSON(_ path: String) -> [String: Any] {
  let data = try! Data(contentsOf: sharedBundle.appending(path: "fixtures/\(path)"))
  return try! JSONSerialization.jsonObject(with: data) as! [String: Any]
}

@MainActor
func makeModel(availability: DeviceAvailability = .available) -> AppModel {
  let folder = FileManager.default.temporaryDirectory.appending(path: "sf-tests-\(UUID().uuidString)")
  let defaults = UserDefaults(suiteName: "sf-tests-\(UUID().uuidString)")!
  return AppModel(folder: folder, defaults: defaults, backend: FakeBackend([], availability: availability))
}

/// A model with the ready workspace loaded: W1, one job, order 1 signed, order 2 refused.
@MainActor
func readyModel() -> AppModel {
  let app = makeModel()
  #expect(app.loadReadyWorkspace())
  return app
}

import Testing
