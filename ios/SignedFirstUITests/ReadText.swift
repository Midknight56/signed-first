import Vision
import XCTest

/// The lines visible inside an element's frame on the screen now, cut words included.
@MainActor
func readLines(_ element: XCUIElement, in app: XCUIApplication, within area: CGRect? = nil) throws -> [String] {
  // Let a drag or a scroll come to rest first, so the picture is not taken mid move.
  Thread.sleep(forTimeInterval: 0.5)
  let image = try XCTUnwrap(XCUIScreen.main.screenshot().image.cgImage)
  let scale = CGFloat(image.width) / app.frame.width
  let frame = area.map { element.frame.intersection($0) } ?? element.frame
  guard !frame.isEmpty else { return [] }
  let crop = try XCTUnwrap(image.cropping(to: CGRect(x: frame.minX * scale, y: frame.minY * scale,
                                                     width: frame.width * scale, height: frame.height * scale).integral))
  // Vision misreads some words on one picture and not on another (a clear "Ledger" came back as "абрэт"), so it reads
  // the crop three ways and keeps every line. A word broken over two lines is broken in all three, so it still fails.
  var lines: [String] = []
  for picture in [crop, try framed(crop, scale: 1), try framed(crop, scale: 2)] {
    let request = VNRecognizeTextRequest()
    request.usesLanguageCorrection = false
    request.recognitionLanguages = ["en-US"]
    try VNImageRequestHandler(cgImage: picture).perform([request])
    // The first guess for a line can be wrong on a clear picture ("Leager" for "Ledger"), so the next two follow it.
    lines += (request.results ?? []).compactMap { $0.topCandidates(1).first?.string }
    lines += (request.results ?? []).flatMap { $0.topCandidates(3).dropFirst().map(\.string) }
  }
  // Vision can return Cyrillic look alikes for Latin words ("а сору" for "a copy"), even set to English.
  let latin: [Character: Character] = ["а": "a", "с": "c", "е": "e", "о": "o", "р": "p", "у": "y", "х": "x",
                                       "А": "A", "С": "C", "Е": "E", "О": "O", "Р": "P", "Х": "X", "В": "B", "М": "M", "Т": "T"]
  return lines.map { String($0.map { latin[$0] ?? $0 }) }
}

/// The crop on a margin of its own corner colour, at a scale.
private func framed(_ crop: CGImage, scale: Int) throws -> CGImage {
  let pad = max(crop.width, crop.height) / 8
  let width = (crop.width + 2 * pad) * scale, height = (crop.height + 2 * pad) * scale
  let corner = try XCTUnwrap(crop.cropping(to: CGRect(x: 2, y: 2, width: 1, height: 1)))
  let context = try XCTUnwrap(CGContext(data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0,
                                        space: CGColorSpaceCreateDeviceRGB(),
                                        bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue))
  context.interpolationQuality = .high
  context.draw(corner, in: CGRect(x: 0, y: 0, width: width, height: height))
  context.draw(crop, in: CGRect(x: pad * scale, y: pad * scale, width: crop.width * scale, height: crop.height * scale))
  return try XCTUnwrap(context.makeImage())
}
