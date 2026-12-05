import SwiftUI
import UIKit

/// The app's look, matched to the Android app: 16-bit console grey plastic
/// with red, yellow, green and purple details, and the two pixel fonts.
enum Look {
    static let hi = Color(red: 0.93, green: 0.93, blue: 0.95)
    static let face = Color(red: 0.79, green: 0.79, blue: 0.82)
    static let faceD = Color(red: 0.70, green: 0.70, blue: 0.75)
    static let shade = Color(red: 0.56, green: 0.56, blue: 0.61)
    static let deep = Color(red: 0.37, green: 0.37, blue: 0.43)
    static let ink = Color(red: 0.15, green: 0.14, blue: 0.18)
    static let red = Color(red: 0.85, green: 0.25, blue: 0.24)
    static let yellow = Color(red: 0.93, green: 0.72, blue: 0.14)
    static let green = Color(red: 0.21, green: 0.64, blue: 0.30)
    static let purple = Color(red: 0.39, green: 0.28, blue: 0.71)
    static let accents = [red, yellow, green, purple]
    static func accent(_ k: Int) -> Color { accents[((k % 4) + 4) % 4] }

    // the night meadow behind everything (from the Android studio)
    static let night = Color(red: 0.10, green: 0.11, blue: 0.20)

    static func head(_ size: CGFloat) -> Font { .custom("PressStart2P-Regular", size: size) }
    static func body(_ size: CGFloat) -> Font { .custom("PixelifySans-Regular", size: size) }
}

/// The studio's palette from the Android app: cream keys with dark brown text on a wood-grain TV cabinet.
enum Pal {
    static func rgb(_ v: UInt32) -> Color { Color(red: Double((v >> 16) & 0xFF) / 255, green: Double((v >> 8) & 0xFF) / 255, blue: Double(v & 0xFF) / 255) }
    static let orange = rgb(0xE8742C), orangeL = rgb(0xF4A259), orangeD = rgb(0xB8521B)
    static let aqua = rgb(0x3FB8AF), aquaL = rgb(0x8FD9D1), aquaD = rgb(0x22706B)
    static let cream = rgb(0xF7EFDC), paper = rgb(0xECDCB9)
    static let brownL = rgb(0xA8774C), brown = rgb(0x7A4A2A), brownD = rgb(0x3D2414)
    static let green = rgb(0x6FA84A), sun = rgb(0xF6C26B), rose = rgb(0xD9786A), honey = rgb(0xD9A03A)
    static let hollows = rgb(0xF2D22E)
    static let osd = Color(red: 0.047, green: 0.063, blue: 0.07).opacity(0.82)
    static let bezel = rgb(0x1B1815)
    /** Each block's colour, as on Android. */
    static func accent(_ id: String) -> Color {
        switch id {
        case "gusts": return aqua
        case "reflections": return aquaD
        case "leaves": return orangeD
        case "minds": return orange
        case "bumble": return honey
        case "pickup": return rose
        case "hollows": return hollows
        default: return brown
        }
    }
    /** Dark brown text on light colours, cream on dark ones. */
    static func textOn(_ c: Color) -> Color {
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        UIColor(c).getRed(&r, green: &g, blue: &b, alpha: &a)
        return (0.299 * r + 0.587 * g + 0.114 * b) * 255 > 168 ? brownD : cream
    }
}

/// Android's pixel box: a fill with a one-pixel dark brown outline (corners notched) and a faint shade
/// along the bottom.
struct PixelBox: ViewModifier {
    var fill: Color
    var border: Color = Pal.brownD
    func body(content: Content) -> some View {
        content.background(Canvas { ctx, size in
            let u: CGFloat = 2, w = size.width, h = size.height
            ctx.fill(Path(CGRect(x: u, y: u, width: w - 2 * u, height: h - 2 * u)), with: .color(fill))
            ctx.fill(Path(CGRect(x: u, y: h - 2 * u, width: w - 2 * u, height: u)), with: .color(Pal.brownD.opacity(0.15)))
            ctx.fill(Path(CGRect(x: u, y: 0, width: w - 2 * u, height: u)), with: .color(border))
            ctx.fill(Path(CGRect(x: u, y: h - u, width: w - 2 * u, height: u)), with: .color(border))
            ctx.fill(Path(CGRect(x: 0, y: u, width: u, height: h - 2 * u)), with: .color(border))
            ctx.fill(Path(CGRect(x: w - u, y: u, width: u, height: h - 2 * u)), with: .color(border))
        })
    }
}

/// The TV cabinet's walnut veneer and the speaker-grille cloth, from the same tiles as Android.
enum Tv {
    private static func hash(_ x: Int, _ y: Int, _ s: Int) -> Int32 {
        var h = Int32(truncatingIfNeeded: x &* 374761393 &+ y &* 668265263 &+ s &* 982451653)
        h = (h ^ Int32(bitPattern: UInt32(bitPattern: h) >> 13)) &* 1274126177
        return h ^ Int32(bitPattern: UInt32(bitPattern: h) >> 16)
    }
    private static func image(_ w: Int, _ h: Int, _ px: (Int, Int) -> UInt32) -> UIImage {
        var data = [UInt8](repeating: 255, count: w * h * 4)
        for y in 0..<h { for x in 0..<w {
            let c = px(x, y), i = (y * w + x) * 4
            data[i] = UInt8((c >> 16) & 0xFF); data[i + 1] = UInt8((c >> 8) & 0xFF); data[i + 2] = UInt8(c & 0xFF)
        } }
        let cs = CGColorSpaceCreateDeviceRGB()
        let ctx = CGContext(data: &data, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4, space: cs, bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)!
        return UIImage(cgImage: ctx.makeImage()!, scale: 0.5, orientation: .up)   // one art pixel = 2 points
    }
    static let woodTile: UIImage = image(192, 64) { x, y in
        let fx = Double(x) / 192, fy = Double(y) / 64
        let f = fy * 9 + 0.45 * sin(2 * .pi * (fx + fy)) + 0.18 * sin(2 * .pi * (fx * 3 + fy * 2)) + 0.06 * sin(2 * .pi * fx * 7)
        let ring = f - floor(f)
        let band = ((Int(floor(f)) % 3) + 3) % 3
        let n = hash(x, y, 1) & 31
        if ring < 0.07 { return 0x3E2414 }
        if ring < 0.16 { return 0x56341F }
        if band == 1 && ring > 0.5 && ring < 0.75 { return 0x775032 }
        return n == 0 ? 0x56341F : 0x6A4128
    }
    static let clothTile: UIImage = image(64, 64) { x, y in
        let over = ((x / 2) + (y / 2)) % 2 == 0
        var c: UInt32 = over ? (x % 2 == 0 ? 0x3A332E : 0x302A26) : (y % 2 == 0 ? 0x302A26 : 0x262120)
        let h = hash(x, y, 7) & 1023
        if h < 5 { c = 0x8C7450 } else if h < 7 { c = 0x9A4A1E }
        return c
    }
    static var wood: some View { Image(uiImage: woodTile).resizable(resizingMode: .tile).interpolation(.none) }
    /** Grille cloth set into the cabinet: a dark recess line, the cloth, and a lit lower lip. */
    static var cloth: some View {
        Image(uiImage: clothTile).resizable(resizingMode: .tile).interpolation(.none)
            .overlay(Rectangle().stroke(Pal.rgb(0x3E2414), lineWidth: 2))
    }
}

/// A raised grey plate with a bevel and an ink outline.
struct Plate: ViewModifier {
    var face: Color = Look.face
    func body(content: Content) -> some View {
        content
            .background(
                ZStack {
                    Rectangle().fill(Look.ink)
                    Rectangle().fill(Look.shade).padding(2)
                    Rectangle().fill(Look.hi).padding(EdgeInsets(top: 2, leading: 2, bottom: 4, trailing: 4))
                    Rectangle().fill(face).padding(4)
                }
            )
    }
}

extension View {
    func plate(_ face: Color = Look.face) -> some View { modifier(Plate(face: face)) }
    func pixelBox(_ fill: Color, border: Color = Pal.brownD) -> some View { modifier(PixelBox(fill: fill, border: border)) }
}

/// A console key: grey, or lit in its colour when on.
struct Key: View {
    let title: String
    var color: Color = Look.purple
    var on = false
    var minWidth: CGFloat = 44
    /** Stretch to the width it's given (several keys sharing a row). */
    var wide = false
    /** The key's face when off, and its text when lit (Hollows: white keys, black on yellow). */
    var face: Color = Pal.cream
    /** The text when lit; by default dark brown or cream, whichever reads on the colour. */
    var litText: Color? = nil
    let action: () -> Void
    @State private var pressed = false

    var body: some View {
        Text(title)
            .font(Look.body(15))
            .lineLimit(1).minimumScaleFactor(0.6)
            .foregroundColor(on && !pressed ? (litText ?? Pal.textOn(color)) : Pal.brownD)
            .padding(.horizontal, wide ? 4 : 10)
            .frame(minWidth: wide ? 0 : minWidth, maxWidth: wide ? .infinity : nil, minHeight: 38)
            .pixelBox(pressed ? Pal.paper : (on ? color : face))
            .offset(y: pressed ? 1 : 0)
            .gesture(DragGesture(minimumDistance: 0)
                .onChanged { _ in pressed = true }
                .onEnded { _ in pressed = false; action() })
    }
}

/// "◀ value ▶" with a small label above.
struct Stepper5: View {
    let label: String
    let value: String
    let step: (Int) -> Void
    /** Tapping the middle (e.g. a list of the choices), as on Android. */
    var middle: (() -> Void)? = nil
    var face: Color = Pal.cream
    /** Slimmer (narrow arrows, smaller text) for rows of three. */
    var compact = false
    var body: some View {
        let aw: CGFloat = compact ? 13 : 22
        HStack(spacing: 0) {
            Text("◀\u{FE0E}").font(Look.body(compact ? 11 : 15)).frame(width: aw).contentShape(Rectangle()).onTapGesture { step(-1) }
            VStack(spacing: 0) {
                Text(label).font(Look.body(compact ? 8 : 10)).foregroundColor(Pal.brown).lineLimit(1).minimumScaleFactor(0.7)
                Text(value).font(Look.body(compact ? 13 : 15)).lineLimit(1).minimumScaleFactor(0.5)
            }.frame(maxWidth: .infinity).contentShape(Rectangle()).onTapGesture { middle?() }
            Text("▶\u{FE0E}").font(Look.body(compact ? 11 : 15)).frame(width: aw).contentShape(Rectangle()).onTapGesture { step(1) }
        }
        .foregroundColor(Pal.brownD)
        .frame(minHeight: compact ? 32 : 38)
        .pixelBox(face)
    }
}
