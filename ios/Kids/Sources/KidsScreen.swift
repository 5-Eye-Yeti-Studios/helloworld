import UIKit
import Shared

/// Little Eye Yeti's colours (the same as on Android: warm and faded, not bright toy colours).
enum Pal {
    static func c(_ hex: UInt32, _ a: CGFloat = 1) -> UIColor {
        UIColor(red: CGFloat((hex >> 16) & 0xFF) / 255, green: CGFloat((hex >> 8) & 0xFF) / 255, blue: CGFloat(hex & 0xFF) / 255, alpha: a)
    }
    static let orange = c(0xE8742C), orangeL = c(0xF4A259), orangeD = c(0xB8541C)
    static let aqua = c(0x3FB8AF), aquaL = c(0x8FD9D1), aquaD = c(0x2A7F79)
    static let cream = c(0xF7EFDC), paper = c(0xECDCB9)
    static let brownL = c(0xA8774C), brown = c(0x7A4A2A), brownD = c(0x3D2414)
    static let greenL = c(0xA9CF6A), green = c(0x6FA84A)
    static let dusk = c(0xE58A5A), rose = c(0xD9786A), honey = c(0xD9A03A)
    static let wood = c(0x6A4128), woodL = c(0x775032), woodD = c(0x56341F), bezel = c(0x1B1815)
    static let rec = c(0xC4513F)
    static let keys = [rose, orangeL, honey, greenL, aquaL, aqua, c(0xB08FA8), rose]
}

/// The one screen: three instruments on the tabs (synth, drums, sampler), each with the silly-effects
/// TV on the left (its dot springs home), its few controls in the middle and eight big keys or pads
/// along the bottom. No words: everything is a picture. Several fingers at once, as on a real keyboard.
final class KidsScreen: UIView {
    private let kids = IosKids.shared
    private let audio = KidsAudio.shared
    var page: Int = Int(IosKids.shared.page)
    private var link: CADisplayLink?
    private let t0 = CACurrentMediaTime()
    private let tap = UIImpactFeedbackGenerator(style: .light)
    private let thud = UINotificationFeedbackGenerator()

    override init(frame: CGRect) {
        super.init(frame: frame)
        isMultipleTouchEnabled = true
        backgroundColor = Pal.wood
        link = CADisplayLink(target: self, selector: #selector(frameTick))
        link?.add(to: .main, forMode: .common)
    }
    required init?(coder: NSCoder) { fatalError() }
    @objc private func frameTick() { setNeedsDisplay() }

    // ------------------------------------------------------------------ layout
    private var tabs = [CGRect](repeating: .zero, count: 3)
    private var rootDown = CGRect.zero, rootUp = CGRect.zero, rootBox = CGRect.zero
    private var xy = CGRect.zero, xyOuter = CGRect.zero, panel = CGRect.zero, keysR = CGRect.zero
    private var keys = [CGRect](repeating: .zero, count: 8)
    private var waves = [CGRect](repeating: .zero, count: 4)
    private var filterTrack = CGRect.zero, filterCol = CGRect.zero, envBtn = CGRect.zero
    private var pitchTrack = CGRect.zero, pitchCol = CGRect.zero
    private var adsr = CGRect.zero, recBtn = CGRect.zero, sampleStrip = CGRect.zero

    private func layoutAll() {
        let s = bounds.inset(by: safeAreaInsets)
        let w = s.width, h = s.height, ox = s.minX, oy = s.minY
        let pad: CGFloat = 10
        let topH = min(max(h * 0.14, 46), 70)
        let tw = topH * 1.22
        for i in 0..<3 { tabs[i] = CGRect(x: ox + pad + CGFloat(i) * (tw + 8), y: oy + pad, width: tw, height: topH) }
        rootUp = CGRect(x: ox + w - pad - 54, y: oy + pad, width: 54, height: topH)
        rootBox = CGRect(x: rootUp.minX - 6 - 74, y: oy + pad, width: 74, height: topH)
        rootDown = CGRect(x: rootBox.minX - 6 - 54, y: oy + pad, width: 54, height: topH)
        let keysH = h < 480 ? min(max(h * 0.2, 64), 92) : min(max(h * 0.27, 80), 150)
        keysR = CGRect(x: ox + pad, y: oy + h - pad - keysH, width: w - 2 * pad, height: keysH)
        let kw = (keysR.width - 7 * 6) / 8
        for i in 0..<8 { keys[i] = CGRect(x: keysR.minX + CGFloat(i) * (kw + 6), y: keysR.minY, width: kw, height: keysR.height) }
        let midT = oy + pad + topH + pad, midB = keysR.minY - pad
        let m = min(max((midB - midT) * 0.2, 26), 44)
        let tvH = midB - midT - 2 * m
        let tvW = min(tvH * 1.35, w * 0.38)
        xyOuter = CGRect(x: ox + pad, y: midT, width: tvW + 2 * m, height: midB - midT)
        xy = CGRect(x: ox + pad + m, y: midT + m, width: tvW, height: tvH)
        panel = CGRect(x: xyOuter.maxX + pad, y: midT, width: ox + w - pad - xyOuter.maxX - pad, height: midB - midT)
        let ph = panel.height, inner: CGFloat = 8
        func column(_ left: CGFloat, env: Bool) -> (CGRect, CGRect) {
            let sw: CGFloat = 48
            let col = CGRect(x: left, y: panel.minY + inner, width: sw + (env ? 56 : 0), height: panel.height - 2 * inner)
            let cx = col.minX + sw / 2
            let track = CGRect(x: cx - 13, y: col.minY + 24, width: 26, height: col.height - 48)
            if env { let bh = min(54, col.height); envBtn = CGRect(x: col.minX + sw + 4, y: col.midY - bh / 2, width: 52, height: bh) }
            return (col, track)
        }
        switch page {
        case 0:
            let g = min((ph - inner * 2 - 6) / 2, min(92, panel.width * 0.14))
            for i in 0..<4 {
                let x = panel.minX + inner + CGFloat(i % 2) * (g + 6)
                let y = panel.minY + inner + CGFloat(i / 2) * (g + 6) + (ph - inner * 2 - 2 * g - 6) / 2
                waves[i] = CGRect(x: x, y: y, width: g, height: g)
            }
            (filterCol, filterTrack) = column(waves[1].maxX + 12, env: true)
        case 1:
            (pitchCol, pitchTrack) = column(panel.minX + inner, env: false)
            (filterCol, filterTrack) = column(pitchCol.maxX + 12, env: true)
        default:
            let sz = min(ph - inner * 2 - 26, (panel.width - 66) * 0.32)
            recBtn = CGRect(x: panel.minX + inner, y: panel.minY + inner, width: sz, height: sz)
            sampleStrip = CGRect(x: recBtn.minX, y: recBtn.maxY + 6, width: sz, height: panel.maxY - inner - recBtn.maxY - 6)
            (filterCol, filterTrack) = column(recBtn.maxX + 12, env: true)
        }
        adsr = CGRect(x: filterCol.maxX + 12, y: panel.minY + inner, width: panel.maxX - inner - filterCol.maxX - 12, height: panel.height - 2 * inner)
    }

    // ------------------------------------------------------------------ drawing helpers
    private var ctx: CGContext!
    private func fill(_ r: CGRect, _ c: UIColor) { ctx.setFillColor(c.cgColor); ctx.fill(r) }
    /// 5 Eye Yeti's cottage-style box: a face with a dark brown border and a light top edge.
    private func plate(_ r: CGRect, _ face: UIColor = Pal.cream) {
        fill(r, Pal.brownD)
        fill(r.insetBy(dx: 3, dy: 3), face)
        fill(CGRect(x: r.minX + 3, y: r.minY + 3, width: r.width - 6, height: 2), UIColor.white.withAlphaComponent(0.35))
        fill(CGRect(x: r.minX + 3, y: r.maxY - 5, width: r.width - 6, height: 2), UIColor.black.withAlphaComponent(0.15))
    }
    private func circle(_ cx: CGFloat, _ cy: CGFloat, _ r: CGFloat, _ c: UIColor) { ctx.setFillColor(c.cgColor); ctx.fillEllipse(in: CGRect(x: cx - r, y: cy - r, width: 2 * r, height: 2 * r)) }
    private func ring(_ cx: CGFloat, _ cy: CGFloat, _ r: CGFloat, _ c: UIColor, _ lw: CGFloat) { ctx.setStrokeColor(c.cgColor); ctx.setLineWidth(lw); ctx.strokeEllipse(in: CGRect(x: cx - r, y: cy - r, width: 2 * r, height: 2 * r)) }
    private func stroke(_ path: CGPath, _ c: UIColor, _ lw: CGFloat) { ctx.addPath(path); ctx.setStrokeColor(c.cgColor); ctx.setLineWidth(lw); ctx.setLineCap(.round); ctx.setLineJoin(.round); ctx.strokePath() }
    private func text(_ s: String, _ center: CGPoint, _ size: CGFloat, _ c: UIColor) {
        let f = UIFont(name: "PressStart2P-Regular", size: size) ?? UIFont.boldSystemFont(ofSize: size)
        let a: [NSAttributedString.Key: Any] = [.font: f, .foregroundColor: c]
        let sz = (s as NSString).size(withAttributes: a)
        (s as NSString).draw(at: CGPoint(x: center.x - sz.width / 2, y: center.y - sz.height / 2), withAttributes: a)
    }

    // ------------------------------------------------------------------ the screen
    private var pressed = [Bool](repeating: false, count: 8)
    private var padFlash = [CGFloat](repeating: 0, count: 8)
    private var dotX: CGFloat = 0, dotY: CGFloat = 0, dotHeld = false
    private let tvs = [TvScene(kind: 0), TvScene(kind: 1), TvScene(kind: 2)]

    override func draw(_ rect: CGRect) {
        guard let c = UIGraphicsGetCurrentContext() else { return }
        ctx = c
        layoutAll()
        // wood all round, with a little grain
        fill(bounds, Pal.wood)
        var y: CGFloat = 0
        while y < bounds.height { fill(CGRect(x: 0, y: y, width: bounds.width, height: 2), Pal.woodD.withAlphaComponent(0.35)); y += 11 + CGFloat(Int(y) % 7) }
        for i in 0..<3 {
            let r = tabs[i], on = page == i
            plate(r, on ? Pal.orange : Pal.cream)
            let ic = on ? Pal.cream : Pal.brownD
            switch i { case 0: waveIcon(r, 3, ic); case 1: drumIcon(r, ic); default: micIcon(r, ic) }
        }
        plate(rootDown); arrow(rootDown, -1)
        plate(rootUp); arrow(rootUp, 1)
        plate(rootBox, Pal.paper)
        text(kids.noteName(), CGPoint(x: rootBox.midX, y: rootBox.midY + 1), 20, Pal.brownD)
        drawXy()
        plate(panel, Pal.paper)
        switch page {
        case 0:
            for i in 0..<4 { let on = Int(kids.wave) == i; plate(waves[i], on ? Pal.aqua : Pal.cream); waveIcon(waves[i], i, on ? Pal.cream : Pal.brownD) }
            filterColumn(); drawAdsr()
        case 1: pitchColumn(); filterColumn(); drawBeats()
        default: drawRec(); filterColumn(); drawAdsr()
        }
        drawKeys()
        if !dotHeld { dotX *= 0.75; dotY *= 0.75; if abs(dotX) < 0.002 { dotX = 0 }; if abs(dotY) < 0.002 { dotY = 0 } }
        kids.setFx(page: Int32(page), x: Float(dotHeld ? dotX : 0), y: Float(dotHeld ? dotY : 0))
        for i in 0..<8 { padFlash[i] *= 0.88 }
    }

    private func arrow(_ r: CGRect, _ dir: CGFloat) {
        let p = CGMutablePath(); let s: CGFloat = 11
        p.move(to: CGPoint(x: r.midX + dir * s, y: r.midY)); p.addLine(to: CGPoint(x: r.midX - dir * s * 0.7, y: r.midY - s)); p.addLine(to: CGPoint(x: r.midX - dir * s * 0.7, y: r.midY + s)); p.closeSubpath()
        ctx.addPath(p); ctx.setFillColor(Pal.brownD.cgColor); ctx.fillPath()
    }

    private func drawXy() {
        let t = CACurrentMediaTime() - t0
        let sx = 0.5 + dotX * (xy.width / 2 - 16) / xy.width, sy = 0.5 + dotY * (xy.height / 2 - 16) / xy.height
        fill(xyOuter, Pal.woodD)
        tvs[page].draw(ctx, xy, t: t, x: sx, y: sy, touching: dotHeld, hits: Int(kids.hits(page: Int32(page))))
        // the four effects, as pictures on the wood round the screen: left, right, up, down
        let o = xyOuter, sz = (xy.minY - o.minY) * 0.5
        let lx = (o.minX + xy.minX) / 2, rx = (xy.maxX + o.maxX) / 2, ty = (o.minY + xy.minY) / 2, by = (xy.maxY + o.maxY) / 2
        let pitch = page != 0
        for pass in 0...1 {
            let col = pass == 0 ? Pal.brownD.withAlphaComponent(0.6) : Pal.cream
            let sh: CGFloat = pass == 0 ? 1.5 : 0
            if pitch { waveSym(lx + sh, xy.midY + sh, sz * 1.1, 1, col) } else { bubbles(lx + sh, xy.midY + sh, sz, col) }
            waveSym(rx + sh, xy.midY + sh, sz * (pitch ? 1.1 : 1), pitch ? 4 : 3, col)
            echoSym(xy.midX + sz * 0.6 + sh, ty + sh, sz, col)
            zigzag(xy.midX + sh, by + sh, sz, col)
        }
    }

    private func slider(_ t: CGRect, _ v: CGFloat, _ color: UIColor) {
        fill(CGRect(x: t.minX + 8, y: t.minY, width: t.width - 16, height: t.height), Pal.brownD)
        let y = t.maxY - v * t.height
        fill(CGRect(x: t.minX + 10, y: y, width: t.width - 20, height: t.maxY - 2 - y), color)
        plate(CGRect(x: t.minX - 8, y: y - 13, width: t.width + 16, height: 26))
        fill(CGRect(x: t.minX - 2, y: y - 1, width: t.width + 4, height: 2), Pal.brown)
    }
    private func filterColumn() {
        let t = filterTrack
        sun(t.midX, t.minY - 12, 9, Pal.honey)
        cloud(t.midX, t.maxY + 13, 8, Pal.brownL)
        slider(t, CGFloat(kids.filter(page: Int32(page))), Pal.aqua)
        let on = kids.filterEnv(page: Int32(page))
        plate(envBtn, on ? Pal.green : Pal.cream)
        envIcon(envBtn, on ? Pal.cream : Pal.brownD)
    }
    private func pitchColumn() {
        let t = pitchTrack
        circle(t.midX, t.minY - 12, 5, Pal.dusk); circle(t.midX, t.maxY + 13, 9, Pal.dusk)
        slider(t, CGFloat(kids.drumPitch), Pal.dusk)
    }

    // the envelope: three handles (attack top, decay/sustain corner, release end)
    private var handles = [CGPoint](repeating: .zero, count: 3)
    private var holdX: CGFloat = 0
    private func adsrPoints() {
        let g = adsr, m: CGFloat = 18, p = Int32(page)
        let x0 = g.minX + m, gw = g.width - 2 * m, top = g.minY + m, bot = g.maxY - m
        let xa = x0 + gw * 0.25 * (0.08 + 0.92 * CGFloat(kids.attackN(page: p)))
        let xd = xa + gw * 0.25 * (0.08 + 0.92 * CGFloat(kids.decayN(page: p)))
        let ys = bot - (bot - top) * CGFloat(kids.sustain(page: p))
        let xs = xd + gw * 0.16
        let xr = xs + gw * 0.34 * (0.08 + 0.92 * CGFloat(kids.releaseN(page: p)))
        handles = [CGPoint(x: xa, y: top), CGPoint(x: xd, y: ys), CGPoint(x: xr, y: bot)]
        holdX = xs
    }
    private func drawAdsr() {
        let g = adsr
        fill(g, Pal.bezel)
        adsrPoints()
        let m: CGFloat = 18, x0 = g.minX + m, bot = g.maxY - m
        let p = CGMutablePath()
        p.move(to: CGPoint(x: x0, y: bot)); p.addLine(to: handles[0]); p.addLine(to: handles[1]); p.addLine(to: CGPoint(x: holdX, y: handles[1].y)); p.addLine(to: handles[2])
        let f = p.mutableCopy()!; f.addLine(to: CGPoint(x: x0, y: bot)); f.closeSubpath()
        ctx.addPath(f); ctx.setFillColor(Pal.aqua.withAlphaComponent(0.3).cgColor); ctx.fillPath()
        stroke(p, Pal.aquaL, 4)
        let cols = [Pal.orange, Pal.honey, Pal.greenL]
        for k in 0..<3 {
            circle(handles[k].x, handles[k].y, 13, Pal.brownD); circle(handles[k].x, handles[k].y, 10, cols[k])
            circle(handles[k].x - 3, handles[k].y - 3, 3, UIColor.white.withAlphaComponent(0.5))
        }
    }
    private func drawBeats() {
        let g = adsr
        fill(g, Pal.bezel)
        let cw = g.width / 4, ch = g.height / 2
        for i in 0..<8 {
            let cx = g.minX + cw * (CGFloat(i % 4) + 0.5), cy = g.minY + ch * (CGFloat(i / 4) + 0.5)
            circle(cx, cy, min(cw, ch) * (0.22 + 0.2 * padFlash[i]), Pal.keys[i].withAlphaComponent(0.25 + 0.75 * padFlash[i]))
        }
    }
    private func drawRec() {
        let r = recBtn, cx = r.midX, cy = r.midY, rad = min(r.width, r.height) / 2
        circle(cx, cy, rad, Pal.brownD)
        let t = CACurrentMediaTime()
        var red = Pal.rec
        if case .recording = audio.rec { red = Pal.rec.withAlphaComponent(0.75 + 0.25 * CGFloat(sin(t * 8))) }
        circle(cx, cy, rad - 5, red)
        circle(cx - rad * 0.25, cy - rad * 0.25, rad * 0.3, UIColor.white.withAlphaComponent(0.25))
        switch audio.rec {
        case .countIn(let b): text("\(b)", CGPoint(x: cx, y: cy + 2), rad * 0.7, Pal.cream)
        case .recording:
            circle(cx, cy, rad * (0.2 + 0.35 * CGFloat(audio.level)), Pal.cream)
            let a = CGMutablePath(); a.addArc(center: CGPoint(x: cx, y: cy), radius: rad - 10, startAngle: -.pi / 2, endAngle: -.pi / 2 + 2 * .pi * CGFloat(min(1, audio.seconds / 10)), clockwise: false)
            stroke(a, Pal.cream, 6)
        case .idle: circle(cx, cy, rad * 0.28, Pal.cream)
        }
        let s = sampleStrip
        if s.height > 10 {
            fill(s, Pal.bezel)
            let n = Int(kids.peakCount()); let bw = s.width / CGFloat(max(1, n))
            for i in 0..<n { let hh = max(1, CGFloat(kids.peak(i: Int32(i))) * (s.height - 6)); fill(CGRect(x: s.minX + CGFloat(i) * bw, y: s.midY - hh / 2, width: max(1, bw - 1), height: hh), Pal.aquaL) }
        }
    }
    private func drawKeys() {
        for i in 0..<8 {
            let r = keys[i], down = page == 1 ? padFlash[i] > 0.6 : pressed[i]
            let off: CGFloat = down ? 3 : 0
            let col = Pal.keys[i]
            plate(CGRect(x: r.minX, y: r.minY + off, width: r.width, height: r.height - off), down ? brighten(col) : col)
            if page == 1 { padIcon(i, r.midX, r.midY + off, min(r.width, r.height) * 0.28) }
            else if i == 0 || i == 7 { star(r.midX, r.maxY - r.height * 0.25 + off, min(r.width, r.height) * 0.12) }
        }
    }
    private func brighten(_ c: UIColor) -> UIColor { var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0; c.getRed(&r, green: &g, blue: &b, alpha: &a); return UIColor(red: r + (1 - r) * 0.4, green: g + (1 - g) * 0.4, blue: b + (1 - b) * 0.4, alpha: 1) }

    // ------------------------------------------------------------------ symbols
    private func waveIcon(_ r: CGRect, _ kind: Int, _ color: UIColor) {
        let w = r.width * 0.56, h = r.height * 0.3, l = r.midX - w / 2, cy = r.midY
        let p = CGMutablePath()
        switch kind {
        case 0: for k in 0...40 { let pt = CGPoint(x: l + w * CGFloat(k) / 40, y: cy - h * CGFloat(sin(2 * Double.pi * Double(k) / 40))); if k == 0 { p.move(to: pt) } else { p.addLine(to: pt) } }
        case 1: p.move(to: CGPoint(x: l, y: cy)); p.addLine(to: CGPoint(x: l + w * 0.25, y: cy - h)); p.addLine(to: CGPoint(x: l + w * 0.75, y: cy + h)); p.addLine(to: CGPoint(x: l + w, y: cy))
        case 2: p.move(to: CGPoint(x: l, y: cy + h)); p.addLine(to: CGPoint(x: l, y: cy - h)); p.addLine(to: CGPoint(x: l + w / 2, y: cy - h)); p.addLine(to: CGPoint(x: l + w / 2, y: cy + h)); p.addLine(to: CGPoint(x: l + w, y: cy + h)); p.addLine(to: CGPoint(x: l + w, y: cy - h))
        default: p.move(to: CGPoint(x: l, y: cy + h)); p.addLine(to: CGPoint(x: l + w / 2, y: cy - h)); p.addLine(to: CGPoint(x: l + w / 2, y: cy + h)); p.addLine(to: CGPoint(x: l + w, y: cy - h)); p.addLine(to: CGPoint(x: l + w, y: cy + h))
        }
        stroke(p, color, 4)
    }
    private func drumIcon(_ r: CGRect, _ color: UIColor) {
        let cx = r.midX, cy = r.midY + 4, w = r.width * 0.26, h = r.height * 0.2
        ctx.setStrokeColor(color.cgColor); ctx.setLineWidth(3.5)
        ctx.strokeEllipse(in: CGRect(x: cx - w, y: cy - h * 1.4, width: 2 * w, height: h * 0.8))
        let p = CGMutablePath()
        p.move(to: CGPoint(x: cx - w, y: cy - h)); p.addLine(to: CGPoint(x: cx - w, y: cy + h * 0.8))
        p.move(to: CGPoint(x: cx + w, y: cy - h)); p.addLine(to: CGPoint(x: cx + w, y: cy + h * 0.8))
        p.addArc(center: CGPoint(x: cx, y: cy + h * 0.8), radius: w, startAngle: 0, endAngle: .pi, clockwise: false)
        p.move(to: CGPoint(x: cx - w * 0.3, y: cy - h * 2.2)); p.addLine(to: CGPoint(x: cx + w * 0.1, y: cy - h * 1.2))
        p.move(to: CGPoint(x: cx + w * 0.6, y: cy - h * 2.3)); p.addLine(to: CGPoint(x: cx + w * 0.3, y: cy - h * 1.2))
        stroke(p, color, 3.5)
    }
    private func micIcon(_ r: CGRect, _ color: UIColor) {
        let cx = r.midX, cy = r.midY - 4, s = r.height * 0.17
        ctx.addPath(CGPath(roundedRect: CGRect(x: cx - s * 0.6, y: cy - s * 1.3, width: s * 1.2, height: s * 1.9), cornerWidth: s * 0.6, cornerHeight: s * 0.6, transform: nil))
        ctx.setFillColor(color.cgColor); ctx.fillPath()
        let p = CGMutablePath()
        p.addArc(center: CGPoint(x: cx, y: cy + s * 0.25), radius: s, startAngle: 0, endAngle: .pi, clockwise: false)
        p.move(to: CGPoint(x: cx, y: cy + s * 1.25)); p.addLine(to: CGPoint(x: cx, y: cy + s * 1.7))
        p.move(to: CGPoint(x: cx - s * 0.6, y: cy + s * 1.7)); p.addLine(to: CGPoint(x: cx + s * 0.6, y: cy + s * 1.7))
        stroke(p, color, 3)
    }
    private func envIcon(_ r: CGRect, _ color: UIColor) {
        let w = r.width * 0.6, h = r.height * 0.42, l = r.midX - w / 2, b = r.midY + h / 2
        let p = CGMutablePath()
        p.move(to: CGPoint(x: l, y: b)); p.addLine(to: CGPoint(x: l + w * 0.15, y: b - h))
        p.addQuadCurve(to: CGPoint(x: l + w * 0.6, y: b - h * 0.35), control: CGPoint(x: l + w * 0.3, y: b - h * 0.3))
        p.addLine(to: CGPoint(x: l + w * 0.75, y: b - h * 0.35)); p.addQuadCurve(to: CGPoint(x: l + w, y: b), control: CGPoint(x: l + w * 0.85, y: b))
        stroke(p, color, 3.5)
    }
    private func sun(_ cx: CGFloat, _ cy: CGFloat, _ r: CGFloat, _ c: UIColor) {
        circle(cx, cy, r * 0.55, c)
        let p = CGMutablePath()
        for k in 0..<8 { let a = Double(k) * Double.pi / 4; p.move(to: CGPoint(x: cx + CGFloat(cos(a)) * r * 0.8, y: cy + CGFloat(sin(a)) * r * 0.8)); p.addLine(to: CGPoint(x: cx + CGFloat(cos(a)) * r * 1.2, y: cy + CGFloat(sin(a)) * r * 1.2)) }
        stroke(p, c, 2.5)
    }
    private func cloud(_ cx: CGFloat, _ cy: CGFloat, _ r: CGFloat, _ c: UIColor) {
        circle(cx - r * 0.8, cy + r * 0.2, r * 0.6, c); circle(cx, cy - r * 0.15, r * 0.8, c); circle(cx + r * 0.8, cy + r * 0.2, r * 0.6, c)
        fill(CGRect(x: cx - r * 0.8, y: cy + r * 0.1, width: r * 1.6, height: r * 0.7), c)
    }
    private func bubbles(_ cx: CGFloat, _ cy: CGFloat, _ s: CGFloat, _ c: UIColor) {
        let lw = max(2.5, s * 0.14)
        ring(cx, cy + s * 0.6, s * 0.55, c, lw); ring(cx + s * 0.4, cy - s * 0.4, s * 0.38, c, lw); ring(cx - s * 0.2, cy - s * 1.1, s * 0.25, c, lw)
    }
    private func waveSym(_ cx: CGFloat, _ cy: CGFloat, _ s: CGFloat, _ cycles: Int, _ c: UIColor) {
        let p = CGMutablePath(), w = s * 1.6, amp = s * (cycles <= 1 ? 0.7 : 0.35)
        for k in 0...32 { let pt = CGPoint(x: cx - w / 2 + w * CGFloat(k) / 32, y: cy - amp * CGFloat(sin(2 * Double.pi * Double(cycles * k) / 32))); if k == 0 { p.move(to: pt) } else { p.addLine(to: pt) } }
        stroke(p, c, max(cycles <= 1 ? 4 : 2.5, s * (cycles <= 1 ? 0.2 : 0.13)))
    }
    private func echoSym(_ cx: CGFloat, _ cy: CGFloat, _ s: CGFloat, _ c: UIColor) {
        circle(cx - s * 0.8, cy, s * 0.22, c)
        for k in 1...3 {
            let p = CGMutablePath(); let rr = s * 0.45 * CGFloat(k)
            p.addArc(center: CGPoint(x: cx - s * 0.8, y: cy), radius: rr, startAngle: -50 * .pi / 180, endAngle: 50 * .pi / 180, clockwise: false)
            stroke(p, c.withAlphaComponent(1 - CGFloat(k) * 0.22), max(3.2 - CGFloat(k) * 0.6, s * (0.18 - CGFloat(k) * 0.03)))
        }
    }
    private func zigzag(_ cx: CGFloat, _ cy: CGFloat, _ s: CGFloat, _ c: UIColor) {
        let p = CGMutablePath(), w = s * 1.6
        for k in 0...6 { let pt = CGPoint(x: cx - w / 2 + w * CGFloat(k) / 6, y: cy + (k % 2 == 0 ? -s * 0.35 : s * 0.35)); if k == 0 { p.move(to: pt) } else { p.addLine(to: pt) } }
        ctx.addPath(p); ctx.setStrokeColor(c.cgColor); ctx.setLineWidth(max(2.5, s * 0.14)); ctx.setLineJoin(.miter); ctx.strokePath()
    }
    private func star(_ cx: CGFloat, _ cy: CGFloat, _ r: CGFloat) {
        let p = CGMutablePath()
        for k in 0..<10 { let a = -Double.pi / 2 + Double(k) * Double.pi / 5; let rr = k % 2 == 0 ? r : r * 0.45; let pt = CGPoint(x: cx + CGFloat(cos(a)) * rr, y: cy + CGFloat(sin(a)) * rr); if k == 0 { p.move(to: pt) } else { p.addLine(to: pt) } }
        p.closeSubpath(); ctx.addPath(p); ctx.setFillColor(Pal.cream.cgColor); ctx.fillPath()
    }
    /// Drum pad pictures: kick, snare, clap, closed hat, open hat, low tom, high tom, cowbell.
    private func padIcon(_ i: Int, _ cx: CGFloat, _ cy: CGFloat, _ s: CGFloat) {
        let ink = Pal.brownD
        ctx.setFillColor(ink.cgColor); ctx.setStrokeColor(ink.cgColor); ctx.setLineWidth(3)
        switch i {
        case 0: circle(cx, cy, s, ink); circle(cx, cy, s * 0.45, UIColor.white.withAlphaComponent(0.33))
        case 1:
            ctx.stroke(CGRect(x: cx - s, y: cy - s * 0.5, width: 2 * s, height: s))
            let p = CGMutablePath(); for k in 0...3 { let x = cx - s + s * 2 * CGFloat(k) / 3; p.move(to: CGPoint(x: x, y: cy - s * 0.5)); p.addLine(to: CGPoint(x: x + s * 0.3, y: cy + s * 0.5)) }; stroke(p, ink, 3)
        case 2:
            ctx.fillEllipse(in: CGRect(x: cx - s, y: cy - s * 0.6, width: s * 0.9, height: s * 1.2)); ctx.fillEllipse(in: CGRect(x: cx + s * 0.1, y: cy - s * 0.6, width: s * 0.9, height: s * 1.2))
            let p = CGMutablePath(); for k in -1...1 { p.move(to: CGPoint(x: cx + CGFloat(k) * s * 0.35, y: cy - s * 0.8)); p.addLine(to: CGPoint(x: cx + CGFloat(k) * s * 0.6, y: cy - s * 1.2)) }; stroke(p, ink, 3)
        case 3:
            ctx.fillEllipse(in: CGRect(x: cx - s, y: cy - s * 0.3, width: 2 * s, height: s * 0.3)); ctx.fillEllipse(in: CGRect(x: cx - s, y: cy, width: 2 * s, height: s * 0.3))
            let p = CGMutablePath(); p.move(to: CGPoint(x: cx, y: cy - s)); p.addLine(to: CGPoint(x: cx, y: cy + s)); stroke(p, ink, 3)
        case 4:
            ctx.fillEllipse(in: CGRect(x: cx - s, y: cy - s * 0.7, width: 2 * s, height: s * 0.35)); ctx.fillEllipse(in: CGRect(x: cx - s, y: cy + s * 0.35, width: 2 * s, height: s * 0.35))
            let p = CGMutablePath(); p.move(to: CGPoint(x: cx, y: cy - s)); p.addLine(to: CGPoint(x: cx, y: cy + s)); stroke(p, ink, 3)
        case 5: ring(cx, cy, s * 0.85, ink, 3); circle(cx, cy, s * 0.15, ink)
        case 6: ring(cx, cy, s * 0.5, ink, 3); circle(cx, cy, s * 0.12, ink)
        default:
            let p = CGMutablePath(); p.move(to: CGPoint(x: cx - s * 0.45, y: cy - s * 0.8)); p.addLine(to: CGPoint(x: cx + s * 0.45, y: cy - s * 0.8)); p.addLine(to: CGPoint(x: cx + s * 0.8, y: cy + s * 0.8)); p.addLine(to: CGPoint(x: cx - s * 0.8, y: cy + s * 0.8)); p.closeSubpath()
            ctx.addPath(p); ctx.setFillColor(ink.cgColor); ctx.fillPath()
        }
    }

    // ------------------------------------------------------------------ touch (several fingers at once)
    private enum Grab { case key(Int), xy, slider(Bool), handle(Int), none }
    private var grabs: [ObjectIdentifier: (Grab, Int)] = [:]   // what each finger holds, and its number
    private var fingerIds = 0
    private var xyFinger: ObjectIdentifier?

    private func keyAt(_ p: CGPoint) -> Int { keys.firstIndex { $0.contains(p) } ?? -1 }
    private func press(_ finger: Int, _ i: Int) {
        kids.keyDown(page: Int32(page), finger: Int32(finger), i: Int32(i))
        if page == 1 { padFlash[i] = 1 } else { pressed[i] = true }
    }
    private func release(_ finger: Int, _ i: Int) {
        kids.keyUp(page: Int32(page), finger: Int32(finger), i: Int32(i))
        pressed[i] = false
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        for t in touches {
            fingerIds = (fingerIds + 1) % 64
            let g = down(t, t.location(in: self), fingerIds)
            grabs[ObjectIdentifier(t)] = (g, fingerIds)
        }
    }
    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        for t in touches {
            guard let e = grabs[ObjectIdentifier(t)] else { continue }
            let (g, f) = e
            let p = t.location(in: self)
            switch g {
            case .key(let i):
                // sliding along the keys plays each one in turn
                let k = keyAt(p)
                if k >= 0 && k != i { release(f, i); press(f, k); grabs[ObjectIdentifier(t)] = (.key(k), f) }
            case .xy: setDot(p)
            case .slider(let pitch): setSlider(pitch, p.y)
            case .handle(let k): dragHandle(k, p)
            case .none: break
            }
        }
    }
    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) { lift(touches) }
    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) { lift(touches) }
    private func lift(_ touches: Set<UITouch>) {
        for t in touches {
            guard let e = grabs.removeValue(forKey: ObjectIdentifier(t)) else { continue }
            let (g, f) = e
            switch g {
            case .key(let i): release(f, i)
            case .xy: dotHeld = false; xyFinger = nil
            case .slider, .handle: kids.save()
            case .none: break
            }
        }
    }

    private func down(_ t: UITouch, _ p: CGPoint, _ finger: Int) -> Grab {
        let k = keyAt(p)
        if k >= 0 { press(finger, k); return .key(k) }
        if xyOuter.contains(p) && xyFinger == nil { xyFinger = ObjectIdentifier(t); dotHeld = true; setDot(p); return .xy }
        for i in 0..<3 where tabs[i].contains(p) {
            if page != i { allUp(); page = i; kids.page = Int32(i); tap.impactOccurred() }
            return .none
        }
        if rootDown.contains(p) { kids.root = kids.root - 1; kids.save(); tap.impactOccurred(); return .none }
        if rootUp.contains(p) { kids.root = kids.root + 1; kids.save(); tap.impactOccurred(); return .none }
        if filterTrack.insetBy(dx: -24, dy: -16).contains(p) { setSlider(false, p.y); return .slider(false) }
        if page == 1 && pitchTrack.insetBy(dx: -24, dy: -16).contains(p) { setSlider(true, p.y); return .slider(true) }
        if envBtn.contains(p) { kids.toggleFilterEnv(page: Int32(page)); kids.save(); tap.impactOccurred(); return .none }
        if page == 0 { for i in 0..<4 where waves[i].contains(p) { kids.wave = Int32(i); kids.save(); tap.impactOccurred(); return .none } }
        if page == 2 && recBtn.contains(p) {
            tap.impactOccurred()
            audio.recordTapped { [weak self] ok in if !ok { self?.thud.notificationOccurred(.warning) } }
            return .none
        }
        if page != 1 && adsr.contains(p) {
            adsrPoints()
            var best = -1; var bd: CGFloat = 44
            for k in 0..<3 { let d = hypot(p.x - handles[k].x, p.y - handles[k].y); if d < bd { bd = d; best = k } }
            if best >= 0 { return .handle(best) }
        }
        return .none
    }

    private func setDot(_ p: CGPoint) {
        dotX = min(1, max(-1, (p.x - xy.midX) / (xy.width / 2 - 16)))
        dotY = min(1, max(-1, -(p.y - xy.midY) / (xy.height / 2 - 16)))
    }
    private func setSlider(_ pitch: Bool, _ y: CGFloat) {
        let t = pitch ? pitchTrack : filterTrack
        let v = Float(min(1, max(0, (t.maxY - y) / t.height)))
        if pitch { kids.drumPitch = v } else { kids.setFilter(page: Int32(page), v: v) }
    }
    private func dragHandle(_ k: Int, _ p: CGPoint) {
        let g = adsr, m: CGFloat = 18, pg = Int32(page)
        let x0 = g.minX + m, gw = g.width - 2 * m, top = g.minY + m, bot = g.maxY - m
        adsrPoints()
        func norm(_ dx: CGFloat, _ span: CGFloat) -> Float { Float(min(1, max(0, (dx / span - 0.08) / 0.92))) }
        switch k {
        case 0: kids.setAttackN(page: pg, n: norm(p.x - x0, gw * 0.25))
        case 1: kids.setDecayN(page: pg, n: norm(p.x - handles[0].x, gw * 0.25)); kids.setSustain(page: pg, v: Float(min(1, max(0, (bot - p.y) / (bot - top)))))
        default: kids.setReleaseN(page: pg, n: norm(p.x - holdX, gw * 0.34))
        }
    }
    private func allUp() {
        for e in grabs.values { if case .key(let i) = e.0 { release(e.1, i) } }
        grabs.removeAll(); dotHeld = false; xyFinger = nil
    }
}

/// The effects pad as a little TV, as on Android: the synth's windy sky, the drums' dashboard at dusk,
/// the sampler's pond. The picture moves with the dot and puffs, revs or ripples with every note.
final class TvScene {
    let kind: Int
    init(kind: Int) { self.kind = kind }
    private var lastHits = 0
    private var parts: [(CGFloat, CGFloat, CGFloat)] = (0..<70).map { _ in (CGFloat.random(in: 0...1), CGFloat.random(in: 0...1), 0.5 + CGFloat.random(in: 0...1)) }
    private var clouds: [(CGFloat, CGFloat, CGFloat)] = (0..<3).map { _ in (CGFloat.random(in: 0...1), 0.08 + CGFloat.random(in: 0...0.3), 0.3 + CGFloat.random(in: 0...0.5)) }
    private var gust: CGFloat = 0, gustY: CGFloat = 0.5
    private var needle: CGFloat = 0
    private var ripples: [[CGFloat]] = []
    private var lastDrop: Double = 0

    private func bands(_ c: CGContext, _ r: CGRect, _ cols: [UIColor]) {
        let h = r.height / CGFloat(cols.count)
        for (i, col) in cols.enumerated() { c.setFillColor(col.cgColor); c.fill(CGRect(x: r.minX, y: r.minY + CGFloat(i) * h, width: r.width, height: h + 1)) }
    }
    private func dot(_ c: CGContext, _ x: CGFloat, _ y: CGFloat, _ col: UIColor, _ s: CGFloat = 2) { c.setFillColor(col.cgColor); c.fill(CGRect(x: x, y: y, width: s, height: s)) }

    func draw(_ c: CGContext, _ r: CGRect, t: Double, x: CGFloat, y: CGFloat, touching: Bool, hits: Int) {
        let pulse = hits != lastHits; lastHits = hits
        c.saveGState()
        let glass = CGPath(roundedRect: r, cornerWidth: min(r.width, r.height) * 0.06 + 4, cornerHeight: min(r.width, r.height) * 0.06 + 4, transform: nil)
        c.addPath(glass); c.clip()
        c.translateBy(x: r.minX, y: r.minY)
        let w = r.width, h = r.height
        switch kind {
        case 0: wind(c, w, h, t, x, y, touching, pulse)
        case 1: dashboard(c, w, h, t, x, y, pulse)
        default: pond(c, w, h, t, x, y, touching, pulse)
        }
        // crosshair, the marker, scanlines
        let mx = x * w, my = (1 - y) * h
        var k: CGFloat = 0
        while k < h { dot(c, mx, k, Pal.cream.withAlphaComponent(0.3)); k += 6 }
        k = 0
        while k < w { dot(c, k, my, Pal.cream.withAlphaComponent(0.3)); k += 6 }
        c.setFillColor(Pal.brownD.cgColor); c.fillEllipse(in: CGRect(x: mx - 9, y: my - 9, width: 18, height: 18))
        c.setFillColor((kind == 1 ? Pal.orange : Pal.cream).cgColor); c.fillEllipse(in: CGRect(x: mx - 6, y: my - 6, width: 12, height: 12))
        k = 0
        c.setFillColor(UIColor.black.withAlphaComponent(0.1).cgColor)
        while k < h { c.fill(CGRect(x: 0, y: k, width: w, height: 1)); k += 3 }
        c.restoreGState()
        c.addPath(glass); c.setStrokeColor(Pal.bezel.cgColor); c.setLineWidth(3); c.strokePath()
    }

    private func wind(_ c: CGContext, _ w: CGFloat, _ h: CGFloat, _ t: Double, _ x: CGFloat, _ y: CGFloat, _ touching: Bool, _ pulse: Bool) {
        bands(c, CGRect(x: 0, y: 0, width: w, height: h), [Pal.aquaL, Pal.c(0x9FDED7), Pal.c(0xB2E5DD), Pal.c(0xC6EBE2), Pal.c(0xDAF0E4), Pal.cream])
        if pulse { gust = 1; gustY = 0.2 + CGFloat.random(in: 0...0.5) }
        gust *= 0.96
        let speed = 0.002 + y * 0.006 + gust * 0.01
        for i in clouds.indices {
            clouds[i].0 += speed * 0.15 * clouds[i].2; if clouds[i].0 > 1.2 { clouds[i].0 = -0.3 }
            let cx = clouds[i].0 * w, cy = clouds[i].1 * h, s = h * 0.08
            c.setFillColor(UIColor.white.withAlphaComponent(0.9).cgColor)
            c.fillEllipse(in: CGRect(x: cx - s * 1.6, y: cy - s * 0.5, width: s * 1.6, height: s)); c.fillEllipse(in: CGRect(x: cx - s * 0.6, y: cy - s * 0.9, width: s * 1.6, height: s * 1.4)); c.fillEllipse(in: CGRect(x: cx + s * 0.6, y: cy - s * 0.4, width: s * 1.4, height: s * 0.9))
        }
        for i in parts.indices {
            var p = parts[i]
            p.1 += CGFloat(sin(Double(p.0) * 9 + t * 1.3)) * 0.004 + CGFloat(cos(Double(p.1) * 7 - t)) * 0.003
            if touching { p.1 += ((1 - y) - p.1) * 0.02 }
            p.1 += (gustY - p.1) * gust * 0.01
            p.0 += speed * p.2 * (0.5 + x)
            if p.0 > 1.05 { p.0 = -0.05; p.1 = CGFloat.random(in: 0...1) }
            parts[i] = p
            let len = min(9, Int(2 + speed * 400 * p.2))
            let col = gust > 0.3 && abs(p.1 - gustY) < 0.15 ? Pal.orange : Pal.cream
            for k in 0..<len { dot(c, p.0 * w - CGFloat(k) * 2, p.1 * h, col) }
        }
        var xx: CGFloat = 0
        c.setFillColor(Pal.brownL.cgColor)
        while xx < w { let y1 = h * 0.86 + CGFloat(sin(Double(xx) * 0.01 + 3)) * h * 0.04; c.fill(CGRect(x: xx, y: y1, width: 2, height: h - y1)); xx += 2 }
    }

    private func pond(_ c: CGContext, _ w: CGFloat, _ h: CGFloat, _ t: Double, _ x: CGFloat, _ y: CGFloat, _ touching: Bool, _ pulse: Bool) {
        let hz = h * 0.28
        bands(c, CGRect(x: 0, y: 0, width: w, height: hz), [Pal.cream, Pal.c(0xF7E7C9), Pal.c(0xF2CFA2), Pal.orangeL])
        bands(c, CGRect(x: 0, y: hz, width: w, height: h - hz), [Pal.aqua, Pal.c(0x37AAA1), Pal.c(0x2F9A93), Pal.c(0x28857F), Pal.aquaD])
        if pulse { ripples.append([0.2 + CGFloat.random(in: 0...0.6), 0.45 + CGFloat.random(in: 0...0.4), 0, 1]) }
        if touching && t - lastDrop > 0.15 { ripples.append([x, 1 - y, 0, 0.7]); lastDrop = t }
        for k in 0..<12 {
            let sx = CGFloat((Double(k * 97) + t * 30 * Double(1 + k % 3)).truncatingRemainder(dividingBy: Double(w + 40))) - 20
            dot(c, sx, hz + CGFloat(2 * (3 + (k * 7) % 30)), Pal.cream, CGFloat(2 * (2 + k % 3)))
        }
        ripples = ripples.compactMap { r0 in
            var r = r0; r[2] += 0.016
            if r[2] > 1.6 { return nil }
            for ringN in 0..<3 {
                let a = r[2] - CGFloat(ringN) * 0.15; if a <= 0 { continue }
                let rx = a * w * 0.25 * r[3], ry = rx * 0.3
                let n = min(80, max(8, Int(rx / 2)))
                for i in 0..<n { let ang = Double(i) * 6.283 / Double(n); dot(c, r[0] * w + CGFloat(cos(ang)) * rx, r[1] * h + CGFloat(sin(ang)) * ry, ringN == 0 ? Pal.cream : Pal.aquaL) }
            }
            return r
        }
        let sway = (x - 0.5) * 10
        for side in 0...1 { for i in 0..<5 {
            let bx = side == 0 ? CGFloat(2 * (3 + i * 3)) : w - CGFloat(2 * (3 + i * 3))
            let top = h * (0.35 + CGFloat(i % 3) * 0.08)
            var yy = h
            while yy > top { dot(c, bx + sway * (1 - (yy - top) / (h - top)) * 2, yy, Pal.brown); yy -= 2 }
            dot(c, bx + sway * 2 - 1, top, Pal.orangeD, 4)
        } }
    }

    private func dashboard(_ c: CGContext, _ w: CGFloat, _ h: CGFloat, _ t: Double, _ x: CGFloat, _ y: CGFloat, _ pulse: Bool) {
        bands(c, CGRect(x: 0, y: 0, width: w, height: h * 0.42), [Pal.c(0x2E3550), Pal.c(0x51466A), Pal.c(0x8C5A6E), Pal.c(0xD9806A), Pal.c(0xF2B07A)])
        c.setFillColor(Pal.c(0x3B3346).cgColor); c.fill(CGRect(x: 0, y: h * 0.36, width: w, height: h * 0.06))
        let vp = w * (0.35 + x * 0.3)
        for k in 0..<6 {
            let ph = CGFloat((t * Double(0.6 + y) + Double(k) / 6).truncatingRemainder(dividingBy: 1))
            let yy = h * 0.37 + ph * h * 0.05
            c.setFillColor(Pal.c(0xF6E7B8, ph).cgColor); c.fill(CGRect(x: vp - 2 * (1 + ph * 4), y: yy, width: 4 * (1 + ph * 4), height: 2))
        }
        c.setFillColor(Pal.c(0x4A3F38).cgColor); c.fill(CGRect(x: 0, y: h * 0.42, width: w, height: h * 0.58))
        c.setFillColor(Pal.c(0x2A221E).cgColor); c.fill(CGRect(x: 0, y: h * 0.42, width: w, height: 4))
        if pulse { needle = 1 }
        needle *= 0.94
        gauge(c, w * 0.28, h * 0.66, h * 0.17, 0.15 + y * 0.7 + needle * 0.15)
        gauge(c, w * 0.72, h * 0.66, h * 0.17, 0.1 + x * 0.8)
    }
    private func gauge(_ c: CGContext, _ cx: CGFloat, _ cy: CGFloat, _ r: CGFloat, _ v: CGFloat) {
        c.setFillColor(Pal.c(0x1A1512).cgColor); c.fillEllipse(in: CGRect(x: cx - r - 2, y: cy - r - 2, width: 2 * r + 4, height: 2 * r + 4))
        c.setFillColor(Pal.c(0xF7EFDC).cgColor); c.fillEllipse(in: CGRect(x: cx - r, y: cy - r, width: 2 * r, height: 2 * r))
        for k in 0...8 { let a = (-210.0 + 240.0 * Double(k) / 8) * Double.pi / 180; dot(c, cx + CGFloat(cos(a)) * r * 0.8 - 1, cy + CGFloat(sin(a)) * r * 0.8 - 1, Pal.c(0x2A221E)) }
        let a = (-210.0 + 240.0 * Double(min(1, max(0, v)))) * Double.pi / 180
        let p = CGMutablePath(); p.move(to: CGPoint(x: cx, y: cy)); p.addLine(to: CGPoint(x: cx + CGFloat(cos(a)) * r * 0.75, y: cy + CGFloat(sin(a)) * r * 0.75))
        c.addPath(p); c.setStrokeColor(Pal.c(0xD8473A).cgColor); c.setLineWidth(2.5); c.strokePath()
    }
}
