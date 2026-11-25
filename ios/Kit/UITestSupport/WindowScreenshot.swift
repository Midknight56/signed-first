import UIKit
import XCTest

/// Crop a screen capture using a rectangle in XCTest screen coordinates, in points.
@MainActor
func cropScreen(to frame: CGRect) throws -> CGImage {
  let screenshot = XCUIScreen.main.screenshot().image
  let image: UIImage
  if screenshot.imageOrientation == .up {
    image = screenshot
  } else {
    let format = UIGraphicsImageRendererFormat()
    format.scale = screenshot.scale
    image = UIGraphicsImageRenderer(size: screenshot.size, format: format).image { _ in
      screenshot.draw(at: .zero)
    }
  }
  let pixels = try XCTUnwrap(image.cgImage)
  // XCUI element frames are in screen points. Take the points from the screenshot itself: the test runner's own
  // UIScreen can report a legacy 320 x 480 screen (no launch screen), which put the crop 1.8 times too low.
  let screenSize = screenshot.size
  let scale = CGAffineTransform(scaleX: CGFloat(pixels.width) / screenSize.width,
                                y: CGFloat(pixels.height) / screenSize.height)
  let pixelFrame = frame.applying(scale).integral
  return try XCTUnwrap(pixels.cropping(to: pixelFrame), "Screen crop is empty for frame \(frame).")
}

@MainActor
func attachWindowScreenshot(_ name: String, of app: XCUIApplication, to test: XCTestCase) throws {
  let frame = app.windows.firstMatch.frame
  let image = UIImage(cgImage: try cropScreen(to: frame))
  let attachment = XCTAttachment(image: image)
  attachment.name = name
  attachment.lifetime = .keepAlways
  test.add(attachment)
}
