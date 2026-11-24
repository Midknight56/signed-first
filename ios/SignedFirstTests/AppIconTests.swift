import Foundation
import ImageIO
import Testing
import UIKit
@testable import Signed_First

/// The app's own icon: the AppMark image set (the board's icon SVG, as a vector) and the 1024 home screen icon drawn
/// from it. Neither holds a credential block.
@MainActor
struct AppIconTests {
  static let assets = URL(filePath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
    .appending(path: "SignedFirst/Assets.xcassets")

  /// The words a credential block leaves behind, kept encoded as in tools/app_mark.py.
  static let words = (try? JSONDecoder().decode([String].self, from: Data(base64Encoded: "WyJtZXRhZGF0YSIsImMycGEiLCJqdW1iZiIsIm1hbmlmZXN0Il0=") ?? Data())) ?? []

  @Test func theAppMarkImageSetLoads() {
    #expect(UIImage(named: "AppMark") != nil)
  }

  @Test func theHomeScreenIconIsOneOpaque1024Picture() throws {
    let url = Self.assets.appending(path: "AppIcon.appiconset/icon-1024.png")
    let source = try #require(CGImageSourceCreateWithURL(url as CFURL, nil), "no icon-1024.png")
    let image = try #require(CGImageSourceCreateImageAtIndex(source, 0, nil))
    #expect(image.width == 1024 && image.height == 1024)
    #expect([CGImageAlphaInfo.none, .noneSkipFirst, .noneSkipLast].contains(image.alphaInfo), "the icon has an alpha channel")
  }

  @Test func noCredentialWordsAreLeft() throws {
    #expect(Self.words.count == 4)
    for file in ["AppMark.imageset/app-mark.svg", "AppMark.imageset/Contents.json", "AppIcon.appiconset/icon-1024.png"] {
      let data = try Data(contentsOf: Self.assets.appending(path: file))
      let text = String(decoding: data, as: UTF8.self).lowercased() + String(data.map { Character(UnicodeScalar($0)) }).lowercased()
      for word in Self.words { #expect(!text.contains(word), "\(file) holds \(word)") }
    }
  }
}
