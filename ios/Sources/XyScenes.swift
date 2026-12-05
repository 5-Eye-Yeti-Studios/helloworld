import SwiftUI
import Shared

/// The XY pad pictures for Reflections (a pond), Leaves (a branching tree), Bumble (a bee over the meadow)
/// and Pickup (a truck's dashboard at dusk), drawn as on Android. Each keeps a little state (ripples,
/// leaves, the bee's flight), so there is one per block.
class XyScene {
    var lastCount = 0
    let block: String
    init(block: String) { self.block = block }
    /// True once each time the block plays a new note.
    func pulse() -> Bool {
        let n = Int(IosStudio.shared.noteCount(id: block))
        let hit = n != lastCount; lastCount = n; return hit
    }
    func draw(_ ctx: GraphicsContext, _ size: CGSize, t: Double, x: CGFloat, y: CGFloat, touching: Bool) {}
    /// The cursor; scenes that have no picture for it get corner brackets round an orange dot.
    func marker(_ ctx: GraphicsContext, _ px: CGFloat, _ py: CGFloat, t: Double) {
        let g: CGFloat = 2, r = g * 4
        for q in 0..<4 {
            let sx: CGFloat = q & 1 == 0 ? -1 : 1, sy: CGFloat = q < 2 ? -1 : 1
            let cx = px + sx * r, cy = py + sy * r
            ctx.fill(Path(CGRect(x: min(cx, cx - sx * g * 2), y: cy - g / 2, width: g * 2, height: g)), with: .color(Pal.cream))
            ctx.fill(Path(CGRect(x: cx - g / 2, y: min(cy, cy - sy * g * 2), width: g, height: g * 2)), with: .color(Pal.cream))
        }
        ctx.fill(Path(CGRect(x: px - g, y: py - g, width: g * 2, height: g * 2)), with: .color(Pal.orange))
    }
    func touch(_ px: CGFloat, _ py: CGFloat, _ size: CGSize) {}

    private static var scenes: [String: XyScene] = [:]
    /// The scene for a block, or nil for the ones drawn elsewhere (sky, swamp).
    static func forBlock(_ id: String) -> XyScene? {
        if let s = scenes[id] { return s }
        let s: XyScene
        switch id {
        case "reflections": s = PondScene(block: id)
        case "leaves": s = TreeScene(block: id)
        case "bumble": s = BeeScene(block: id)
        case "pickup": s = DashScene(block: id)
        default: return nil
        }
        scenes[id] = s
        return s
    }

    // ---- small drawing helpers
    static func c(_ v: UInt32) -> Color { Pal.rgb(v & 0xFFFFFF) }
    static func bands(_ ctx: GraphicsContext, _ r: CGRect, _ cols: [UInt32]) {
        let bh = r.height / CGFloat(cols.count)
        for (i, v) in cols.enumerated() { ctx.fill(Path(CGRect(x: r.minX, y: r.minY + bh * CGFloat(i), width: r.width, height: bh + 1)), with: .color(c(v))) }
    }
    static func dot(_ ctx: GraphicsContext, _ x: CGFloat, _ y: CGFloat, _ col: Color, _ s: CGFloat = 2) {
        ctx.fill(Path(CGRect(x: (x / 2).rounded(.down) * 2, y: (y / 2).rounded(.down) * 2, width: s, height: s)), with: .color(col))
    }
    /// A pixel sprite centred on (cx, cy), with the app's sprite colour keys and a dark outline.
    static func sprite(_ ctx: GraphicsContext, _ rows: [String], _ cx: CGFloat, _ cy: CGFloat, px: CGFloat,
                       colors: [Character: UInt32] = [:], outline: UInt32? = 0x3D2414, flip: Bool = false) {
        let grid = rows.map { Array($0) }
        let o = outline != nil ? 1 : 0
        let h = grid.count + 2 * o, w = (grid.map { $0.count }.max() ?? 0) + 2 * o
        let x0 = cx - px * CGFloat(w) / 2, y0 = cy - px * CGFloat(h) / 2
        func filled(_ x: Int, _ y: Int) -> Character? {
            let ry = y - o, rx0 = x - o
            guard ry >= 0, ry < grid.count else { return nil }
            let rx = flip ? grid[ry].count - 1 - rx0 : rx0
            guard rx >= 0, rx < grid[ry].count else { return nil }
            let ch = grid[ry][rx]; return (ch == "." || ch == " ") ? nil : ch
        }
        for yy in 0..<h { for xx in 0..<w {
            var col: UInt32?
            if let ch = filled(xx, yy) { col = colors[ch] ?? PixelSprite.keys[ch] ?? 0x3D2414 }
            else if let ol = outline, filled(xx - 1, yy) != nil || filled(xx + 1, yy) != nil || filled(xx, yy - 1) != nil || filled(xx, yy + 1) != nil { col = ol }
            if let col { ctx.fill(Path(CGRect(x: x0 + CGFloat(xx) * px, y: y0 + CGFloat(yy) * px, width: px + 0.3, height: px + 0.3)), with: .color(c(col))) }
        } }
    }
}

// ------------------------------------------------------------------ Reflections: a pond at sunset
final class PondScene: XyScene {
    private var ripples: [[CGFloat]] = []   // x, y (0..1), age, size
    private var lastTouch = 0.0
    private let drop = ["...A...", "...A...", "..AAA..", "..AAA..", ".AaAAA.", ".aAAAA.", ".AAAAA.", "..qAq.."]
    override func touch(_ px: CGFloat, _ py: CGFloat, _ size: CGSize) {
        let now = Date().timeIntervalSinceReferenceDate
        if now - lastTouch > 0.12 { ripples.append([px / size.width, py / size.height, 0, 0.8]); lastTouch = now }
    }
    override func draw(_ ctx: GraphicsContext, _ size: CGSize, t: Double, x: CGFloat, y: CGFloat, touching: Bool) {
        let w = size.width, h = size.height, g: CGFloat = 2
        let hz = h * 0.28
        XyScene.bands(ctx, CGRect(x: 0, y: 0, width: w, height: hz), [0xF7EFDC, 0xF7E7C9, 0xF2CFA2, 0xF4A259])
        XyScene.bands(ctx, CGRect(x: 0, y: hz, width: w, height: h - hz), [0x3FB8AF, 0x37AAA1, 0x2F9A93, 0x28857F, 0x22706B])
        if pulse() { ripples.append([0.2 + .random(in: 0...0.6), 0.45 + .random(in: 0...0.4), 0, 1]) }
        // glints drifting on the water
        for k in 0..<12 {
            let sx = CGFloat((Double(k * 97) + t * 30 * Double(1 + k % 3)).truncatingRemainder(dividingBy: Double(w + 40))) - 20
            let sy = hz + g * CGFloat(3 + (k * 7) % 30)
            ctx.fill(Path(CGRect(x: (sx / g).rounded(.down) * g, y: sy, width: g * CGFloat(2 + k % 3), height: g)), with: .color(Pal.cream))
        }
        ripples = ripples.compactMap { r in
            var r = r; r[2] += 0.016
            return r[2] > 1.6 ? nil : r
        }
        for r in ripples {
            for ring in 0..<3 {
                let a = r[2] - CGFloat(ring) * 0.15
                if a <= 0 { continue }
                let rx = a * w * 0.25 * r[3], ry = rx * 0.3
                let n = max(8, min(80, Int(rx / g)))
                for i in 0..<n {
                    let ang = CGFloat(i) * 6.283 / CGFloat(n)
                    XyScene.dot(ctx, r[0] * w + cos(ang) * rx, r[1] * h + sin(ang) * ry, ring == 0 ? Pal.cream : Pal.aquaL)
                }
            }
        }
        // reeds at both edges, leaning with X
        let sway = (x - 0.5) * 10
        for side in 0...1 { for i in 0..<5 {
            let bx = side == 0 ? g * CGFloat(3 + i * 3) : w - g * CGFloat(3 + i * 3)
            let top = h * (0.35 + CGFloat(i % 3) * 0.08)
            var yy = h
            while yy > top { XyScene.dot(ctx, bx + sway * (1 - (yy - top) / (h - top)) * g, yy, Pal.brown); yy -= g }
            XyScene.dot(ctx, bx + sway * g - g / 2, top, Pal.orangeD, 4)
        } }
    }
    override func marker(_ ctx: GraphicsContext, _ px: CGFloat, _ py: CGFloat, t: Double) {
        XyScene.sprite(ctx, drop, px, py, px: 3)
    }
}

// ------------------------------------------------------------------ Leaves: a branching tree
final class TreeScene: XyScene {
    private struct Seg { let x0, y0, x1, y1, th: CGFloat }
    private struct Leaf { let x, y: CGFloat; let born, life: Double; let flip: Bool; let stageOffset: Int }
    private var segs: [Seg] = []
    private var spots: [(CGFloat, CGFloat, CGFloat, CGFloat)] = []   // x, y, normal x, normal y
    private var built = CGSize.zero
    private var leaves: [Leaf] = []
    private var read: Int64 = 0
    private let stages: [(UInt32, UInt32)] = [(0x3F7A3A, 0x6FA84A), (0x6FA84A, 0xA9CF6A), (0xA9CF6A, 0xF7EFDC), (0xF6C26B, 0xF7EFDC),
                                              (0xE8742C, 0xF4A259), (0xB8521B, 0xE8742C), (0xA8774C, 0xF4A259)]
    private let leafRows = ["..oo", ".oOO", "oOO.", "OO..", "D..."]

    private func build(_ w: CGFloat, _ h: CGFloat) {
        segs = []; spots = []; built = CGSize(width: w, height: h)
        var seed: UInt64 = 11
        func rnd() -> CGFloat { seed = seed &* 6364136223846793005 &+ 1442695040888963407; return CGFloat((seed >> 33) % 10000) / 10000 }
        let g: CGFloat = 2
        func branch(_ x: CGFloat, _ y: CGFloat, _ ang: CGFloat, _ len: CGFloat, _ th: CGFloat, _ depth: Int) {
            let x2 = x + cos(ang) * len, y2 = y + sin(ang) * len
            segs.append(Seg(x0: x, y0: y, x1: x2, y1: y2, th: th))
            if depth >= 1 {
                let steps = max(2, Int(len / (g * 3)))
                for k in 1...steps { let f = CGFloat(k) / CGFloat(steps); spots.append((x + (x2 - x) * f, y + (y2 - y) * f, -sin(ang), cos(ang))) }
            }
            if depth < 3 {
                let kids = depth == 0 ? 6 : 3
                for k in 0..<kids {
                    let f = 0.25 + 0.7 * (CGFloat(k) + rnd() * 0.5) / CGFloat(kids)
                    let side: CGFloat = k % 2 == 0 ? -1 : 1
                    branch(x + (x2 - x) * f, y + (y2 - y) * f, ang + side * (0.45 + rnd() * 0.5), len * (0.42 + rnd() * 0.18) * (1.1 - f * 0.4), max(1, th * 0.6), depth + 1)
                }
            }
        }
        branch(-g * 2, h * 0.82, -0.42, w * 0.95, 5, 0)
    }

    override func draw(_ ctx: GraphicsContext, _ size: CGSize, t: Double, x: CGFloat, y: CGFloat, touching: Bool) {
        let w = size.width, h = size.height, g: CGFloat = 2
        if built != size { build(w, h) }
        XyScene.bands(ctx, CGRect(origin: .zero, size: size), [0xF7EFDC, 0xF5EAD2, 0xF2E4C7, 0xECDCB9])
        ctx.fill(Path(CGRect(x: 0, y: h - g * 5, width: w, height: g * 5)), with: .color(Pal.brown))
        for s in segs {
            let n = max(1, Int(hypot(s.x1 - s.x0, s.y1 - s.y0) / g))
            let th = max(1, s.th.rounded(.down))
            for k in 0...n {
                let f = CGFloat(k) / CGFloat(n)
                XyScene.dot(ctx, s.x0 + (s.x1 - s.x0) * f - th * g / 2, s.y0 + (s.y1 - s.y0) * f - th * g / 2, Pal.brown, th * g)
            }
        }
        // each grain sprouts a leaf somewhere on the tree, spread across every twig
        let st = IosStudio.shared
        let written = st.grainWritten()
        if !spots.isEmpty {
            for a in st.grainsFrom(from: read) {
                let center = Int(CGFloat(a.floatValue) * CGFloat(spots.count - 1))
                let spread = max(1, Int(Double(spots.count) * 0.18))
                let sp = spots[min(spots.count - 1, max(0, center + Int.random(in: -spread...spread)))]
                let off = (Bool.random() ? 1 : -1) * g * (1 + .random(in: 0...4))
                leaves.append(Leaf(x: sp.0 + sp.2 * off, y: sp.1 + sp.3 * off, born: t, life: 0.25 + .random(in: 0...0.7), flip: .random(), stageOffset: .random(in: 0...1)))
            }
        }
        read = written
        if leaves.count > 220 { leaves.removeFirst(leaves.count - 220) }
        leaves.removeAll { (t - $0.born) / $0.life >= 1 }
        for l in leaves {
            let k = (t - l.born) / l.life
            let grow = min(1, k / 0.2)
            let si = min(stages.count - 1, max(0, Int(k * Double(stages.count)) + l.stageOffset))
            XyScene.sprite(ctx, leafRows, l.x, l.y, px: g * CGFloat(0.5 + grow * 1.1), colors: ["O": stages[si].0, "o": stages[si].1], flip: l.flip)
        }
    }
}

// ------------------------------------------------------------------ Bumble: a bee over the meadow
final class BeeScene: XyScene {
    private var bx: CGFloat = 0.5, by: CGFloat = 0.5
    private var trail: [CGPoint] = []
    private var pollen: [[CGFloat]] = []
    private let bee = ["..aa...aa..", ".aWWa.aWWa.", "..aaDDDaa..", "..DhhhhhD..", ".DDDDDDDDD.", ".DhWhhhWhD.", ".DDDDDDDDD.", "..DhhhhhD..", "...DDDDD..."]
    override func draw(_ ctx: GraphicsContext, _ size: CGSize, t: Double, x: CGFloat, y: CGFloat, touching: Bool) {
        let w = size.width, h = size.height, g: CGFloat = 2
        XyScene.bands(ctx, CGRect(x: 0, y: 0, width: w, height: h * 0.7), [0x8FD9D1, 0xC6EBE2, 0xF7EFDC, 0xF6C26B])
        XyScene.bands(ctx, CGRect(x: 0, y: h * 0.7, width: w, height: h * 0.3), [0xA9CF6A, 0x6FA84A, 0x3F7A3A])
        let grass = XyScene.c(0x3F7A3A)
        for i in 0..<14 {
            let gx = w * (0.03 + CGFloat(i) * 0.07), gy = h * (0.76 + CGFloat(i % 3) * 0.05)
            ctx.fill(Path(CGRect(x: gx, y: gy - g * 3, width: g, height: g * 3)), with: .color(grass))
            ctx.fill(Path(CGRect(x: gx + g, y: gy - g * 2, width: g, height: g * 2)), with: .color(grass))
            ctx.fill(Path(CGRect(x: gx - g, y: gy - g * 2, width: g, height: g * 2)), with: .color(grass))
        }
        // the hive
        let hx = w - g * 14, hy = g * 4
        for r in 0..<5 {
            ctx.fill(Path(CGRect(x: hx + g * (r % 2 == 0 ? 1 : 0), y: hy + CGFloat(r) * g * 2, width: g * (r % 2 == 0 ? 8 : 10), height: g * 2)),
                     with: .color(r % 2 == 0 ? Pal.honey : Pal.orangeD))
        }
        // the bee follows the pad with a little lag and a wobble
        bx += (x - bx) * 0.08; by += ((1 - y) - by) * 0.08
        let wob = CGFloat(sin(t * 12)) * g
        trail.append(CGPoint(x: bx * w, y: by * h + wob))
        if trail.count > 40 { trail.removeFirst() }
        for (i, p) in trail.enumerated() where i % 3 == 0 { XyScene.dot(ctx, p.x, p.y, Pal.brownD.opacity(Double(i) / 60)) }
        if pulse() { for _ in 0..<6 { pollen.append([bx * w, by * h, .random(in: -1...1), .random(in: -2...0), 1]) } }
        pollen = pollen.compactMap { p in
            var p = p; p[0] += p[2] * g * 0.6; p[1] += p[3] * g * 0.6; p[3] += 0.08; p[4] -= 0.03
            return p[4] <= 0 ? nil : p
        }
        for p in pollen { XyScene.dot(ctx, p[0], p[1], Pal.sun) }
        let wing: CGFloat = Int(t * 20) % 2 == 0 ? 0 : g
        XyScene.sprite(ctx, bee, bx * w, by * h + wob - wing, px: g * 2)
    }
    override func marker(_ ctx: GraphicsContext, _ px: CGFloat, _ py: CGFloat, t: Double) {
        ctx.fill(Path(CGRect(x: px - 2, y: py - 2, width: 4, height: 4)), with: .color(Pal.honey))
    }
}

// ------------------------------------------------------------------ Pickup: a 1990s truck dashboard, the key is the cursor
final class DashScene: XyScene {
    private var needle: CGFloat = 0
    private let key = [
        "..kkkkkk...........",
        ".kKKKKKKk..........",
        "kKKoKKrKKk.........",
        "kKKKKKKKKsssssssss.",
        "kKKbKKbKKsSSSSSSSSs",
        "kKKKKKKKKsSsSSsSsS.",
        "kKKcKKKKKsss.s..s..",
        ".kKKKKKKk..........",
        "..kkkkkk...........",
    ]
    private let keyCols: [Character: UInt32] = ["k": 0x141414, "K": 0x2E2E30, "o": 0x7A7A80, "r": 0xD8473A, "b": 0x5A5A60, "c": 0x101010, "s": 0x8E9399, "S": 0xD4D8DD]
    override func draw(_ ctx: GraphicsContext, _ size: CGSize, t: Double, x: CGFloat, y: CGFloat, touching: Bool) {
        let w = size.width, h = size.height, g: CGFloat = 2
        // windshield: the road ahead at dusk
        XyScene.bands(ctx, CGRect(x: 0, y: 0, width: w, height: h * 0.42), [0x2E3550, 0x51466A, 0x8C5A6E, 0xD9806A, 0xF2B07A])
        ctx.fill(Path(CGRect(x: 0, y: h * 0.36, width: w, height: h * 0.06)), with: .color(XyScene.c(0x3B3346)))
        let vp = w * (0.35 + x * 0.3)
        for k in 0..<6 {
            let ph = CGFloat((t * Double(0.6 + y) + Double(k) / 6).truncatingRemainder(dividingBy: 1))
            let yy = h * 0.37 + ph * h * 0.05
            ctx.fill(Path(CGRect(x: vp - g * (1 + ph * 4), y: yy, width: g * (1 + ph * 4) * 2, height: g)), with: .color(XyScene.c(0xF6E7B8).opacity(Double(ph))))
        }
        // the dash
        ctx.fill(Path(CGRect(x: 0, y: h * 0.42, width: w, height: h * 0.58)), with: .color(XyScene.c(0x4A3F38)))
        ctx.fill(Path(CGRect(x: 0, y: h * 0.42, width: w, height: g * 2)), with: .color(XyScene.c(0x2A221E)))
        for yy in 0..<6 { ctx.fill(Path(CGRect(x: 0, y: h * 0.48 + CGFloat(yy) * h * 0.09, width: w, height: g)), with: .color(XyScene.c(0x544840))) }
        // gauges
        if pulse() { needle = 1 }
        needle *= 0.94
        gauge(ctx, w * 0.28, h * 0.62, h * 0.15, 0.15 + y * 0.7 + needle * 0.15, "RPM")
        gauge(ctx, w * 0.72, h * 0.62, h * 0.15, 0.1 + x * 0.8, "MPH")
        // the radio with a lit display
        let rr = CGRect(x: w * 0.38, y: h * 0.80, width: w * 0.24, height: h * 0.13)
        ctx.fill(Path(rr), with: .color(XyScene.c(0x1A1512)))
        ctx.fill(Path(rr.insetBy(dx: g, dy: g)), with: .color(XyScene.c(0x2A221E)))
        ctx.fill(Path(CGRect(x: w * 0.40, y: h * 0.83, width: w * 0.20, height: h * 0.05)), with: .color(XyScene.c(0x7FD9A8)))
        let bars = min(8, Int(IosStudio.shared.activeVoices(id: block)))
        for k in 0..<bars {
            let bh = g * CGFloat(1 + k % 3)
            ctx.fill(Path(CGRect(x: w * 0.41 + CGFloat(k) * g * 2, y: h * 0.87 - bh, width: g, height: bh)), with: .color(XyScene.c(0x2A5A44)))
        }
        // the ignition slot
        ctx.fill(Path(CGRect(x: w * 0.86, y: h * 0.84, width: g * 4, height: g * 2)), with: .color(XyScene.c(0x1A1512)))
    }
    private func gauge(_ ctx: GraphicsContext, _ cx: CGFloat, _ cy: CGFloat, _ r: CGFloat, _ v: CGFloat, _ label: String) {
        let g: CGFloat = 2
        for (rad, col) in [(r + g, 0x1A1512), (r, 0xEDE3CC), (r - g * 2, 0xF7EFDC)] as [(CGFloat, UInt32)] {
            ctx.fill(Path(ellipseIn: CGRect(x: cx - rad, y: cy - rad, width: rad * 2, height: rad * 2)), with: .color(XyScene.c(col)))
        }
        for k in 0...8 {
            let a = (-210.0 + 240.0 * Double(k) / 8) * .pi / 180
            XyScene.dot(ctx, cx + CGFloat(cos(a)) * r * 0.8, cy + CGFloat(sin(a)) * r * 0.8, XyScene.c(0x2A221E))
        }
        let a = (-210.0 + 240.0 * Double(min(1, max(0, v)))) * .pi / 180
        var k: CGFloat = 0
        while k < r * 0.75 { XyScene.dot(ctx, cx + CGFloat(cos(a)) * k, cy + CGFloat(sin(a)) * k, XyScene.c(0xD8473A)); k += g * 0.7 }
        ctx.draw(Text(label).font(Look.head(8)).foregroundColor(XyScene.c(0x2A221E)), at: CGPoint(x: cx, y: cy + r * 0.45))
    }
    override func marker(_ ctx: GraphicsContext, _ px: CGFloat, _ py: CGFloat, t: Double) {
        XyScene.sprite(ctx, key, px, py, px: 2.6, colors: keyCols, outline: nil)
    }
}
