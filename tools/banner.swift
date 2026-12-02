// Renders the TorrShelf launcher art to PNG at a given density scale.
//   Banner (320x180 dp):   swift tools/banner.swift app/src/main/res/drawable-xhdpi/banner.png 2
//                          swift tools/banner.swift app/src/main/res/drawable-xxxhdpi/banner.png 4
//   Adaptive icon fg (108 dp): swift tools/banner.swift app/src/main/res/mipmap-<d>/ic_launcher_fg.png <1|1.5|2|3|4> icon
//   Legacy icon (48 dp):       same with scale <k>*48/108, output mipmap-<d>/ic_launcher.png
// usage: swift banner.swift <out.png> <scale> [icon]
import AppKit
import CoreText

let args = CommandLine.arguments
let out = args[1]
let s = CGFloat(Double(args[2])!)
let icon = args.count > 3 && args[3] == "icon"
let W = (icon ? 108 : 320) * s, H = (icon ? 108 : 180) * s

let cs = CGColorSpaceCreateDeviceRGB()
let ctx = CGContext(data: nil, width: Int(W), height: Int(H), bitsPerComponent: 8, bytesPerRow: 0,
                    space: cs, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
// Design coordinates: origin top-left, 320x180.
ctx.translateBy(x: 0, y: H)
ctx.scaleBy(x: s, y: -s)

func c(_ hex: UInt32, _ a: CGFloat = 1) -> CGColor {
    CGColor(red: CGFloat((hex >> 16) & 0xFF) / 255, green: CGFloat((hex >> 8) & 0xFF) / 255,
            blue: CGFloat(hex & 0xFF) / 255, alpha: a)
}
func grad(_ rect: CGRect, _ a: UInt32, _ b: UInt32, vertical: Bool = true, radius: CGFloat = 0) {
    ctx.saveGState()
    ctx.addPath(CGPath(roundedRect: rect, cornerWidth: radius, cornerHeight: radius, transform: nil))
    ctx.clip()
    let g = CGGradient(colorsSpace: cs, colors: [c(a), c(b)] as CFArray, locations: [0, 1])!
    let end = vertical ? CGPoint(x: rect.minX, y: rect.maxY) : CGPoint(x: rect.maxX, y: rect.minY)
    ctx.drawLinearGradient(g, start: CGPoint(x: rect.minX, y: rect.minY), end: end, options: [])
    ctx.restoreGState()
}

// Background
grad(CGRect(x: 0, y: 0, width: 320, height: 180), 0x16222F, 0x0B0E13)
if icon {  // square 108-unit canvas: fit the shelf scene (x 22..154, y 38..136) into the 66-unit safe zone
    let k: CGFloat = 70.0 / 132.0
    ctx.translateBy(x: 54 - 88 * k, y: 54 - 87 * k)
    ctx.scaleBy(x: k, y: k)
}
// Soft amber glow behind the shelf
ctx.saveGState()
let glow = CGGradient(colorsSpace: cs, colors: [c(0xFFB300, 0.18), c(0xFFB300, 0)] as CFArray, locations: [0, 1])!
ctx.drawRadialGradient(glow, startCenter: CGPoint(x: 92, y: 96), startRadius: 0,
                       endCenter: CGPoint(x: 92, y: 96), endRadius: 90, options: [])
ctx.restoreGState()

// Covers standing on the shelf (bottom at y = 124)
let base: CGFloat = 124
struct Cover { let x, w, h: CGFloat; let a, b: UInt32; let tilt: CGFloat }
let covers = [
    Cover(x: 30, w: 24, h: 66, a: 0x56CCF2, b: 0x2F80ED, tilt: 0),
    Cover(x: 58, w: 24, h: 74, a: 0xE05BFF, b: 0x8E5BFF, tilt: 0),
    Cover(x: 86, w: 34, h: 86, a: 0xFFC107, b: 0xFF8F00, tilt: 0),
    Cover(x: 125, w: 22, h: 62, a: 0x6B7788, b: 0x4F5B6B, tilt: -0.17),
]
for cv in covers {
    ctx.saveGState()
    if cv.tilt != 0 {  // lean the last cover against its neighbour
        ctx.translateBy(x: cv.x, y: base)
        ctx.rotate(by: -cv.tilt)
        ctx.translateBy(x: -cv.x, y: -base)
    }
    let r = CGRect(x: cv.x, y: base - cv.h, width: cv.w, height: cv.h)
    ctx.setShadow(offset: CGSize(width: 0, height: 3), blur: 6, color: c(0x000000, 0.5))
    ctx.setFillColor(c(cv.b))
    ctx.addPath(CGPath(roundedRect: r, cornerWidth: 3, cornerHeight: 3, transform: nil)); ctx.fillPath()
    ctx.setShadow(offset: .zero, blur: 0, color: nil)
    grad(r, cv.a, cv.b, radius: 3)
    // spine highlight
    ctx.setFillColor(c(0xFFFFFF, 0.18))
    ctx.fill(CGRect(x: r.minX + 3, y: r.minY + 5, width: 2, height: r.height - 10))
    ctx.restoreGState()
}
// Play triangle on the amber cover
let pc = CGPoint(x: 103 + 1.5, y: base - 43)
ctx.setFillColor(c(0x1A1200))
ctx.move(to: CGPoint(x: pc.x - 7, y: pc.y - 10))
ctx.addLine(to: CGPoint(x: pc.x + 9, y: pc.y))
ctx.addLine(to: CGPoint(x: pc.x - 7, y: pc.y + 10))
ctx.closePath(); ctx.fillPath()

// Shelf plank
grad(CGRect(x: 22, y: base, width: 132, height: 9), 0x5A6878, 0x2C3542, radius: 2)
ctx.setFillColor(c(0x000000, 0.35))
ctx.fill(CGRect(x: 26, y: base + 9, width: 124, height: 3))

if !icon {
// Wordmark: "Torr" light, "Shelf" amber; fit into the right area
func font(_ size: CGFloat) -> CTFont {
    CTFontCreateWithName("AvenirNext-DemiBold" as CFString, size, nil)
}
let left: CGFloat = 166, maxW: CGFloat = 320 - left - 14
var size: CGFloat = 34
var line: CTLine!
repeat {
    let f = font(size)
    let str = NSMutableAttributedString(string: "TorrShelf", attributes: [
        NSAttributedString.Key(kCTFontAttributeName as String): f,
        NSAttributedString.Key(kCTForegroundColorAttributeName as String): c(0xE9EEF5)])
    str.addAttribute(NSAttributedString.Key(kCTForegroundColorAttributeName as String), value: c(0xFFB300),
                     range: NSRange(location: 4, length: 5))
    line = CTLineCreateWithAttributedString(str)
    if CTLineGetTypographicBounds(line, nil, nil, nil) <= Double(maxW) { break }
    size -= 1
} while size > 10
ctx.saveGState()
ctx.textMatrix = CGAffineTransform(scaleX: 1, y: -1)  // undo the flip for glyphs
ctx.textPosition = CGPoint(x: left, y: 100)
CTLineDraw(line, ctx)
ctx.restoreGState()
// Thin amber underline accent
ctx.setFillColor(c(0xFFB300, 0.85))
ctx.addPath(CGPath(roundedRect: CGRect(x: left + 1, y: 110, width: 26, height: 3), cornerWidth: 1.5, cornerHeight: 1.5, transform: nil))
ctx.fillPath()
}

let img = ctx.makeImage()!
let rep = NSBitmapImageRep(cgImage: img)
try! rep.representation(using: .png, properties: [:])!.write(to: URL(fileURLWithPath: out))
print("ok \(Int(W))x\(Int(H))")
