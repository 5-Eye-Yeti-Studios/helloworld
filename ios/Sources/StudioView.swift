import SwiftUI
import UniformTypeIdentifiers
import Shared

/// The studio: the blocks down the left, the block in front (XY pad and chords, pads, or its steps),
/// the clip bar along the bottom, and the transport, sound, the Clip Launcher, Flowers and the mixer
/// along the top. Everything runs on the shared session, the same as the Android app.
struct StudioView: View {
    let project: String
    let close: () -> Void
    @ObservedObject private var m = StudioModel.shared
    private var s: Session { m.s }
    /// Per melodic block: its step sequencer in view instead of the strum pad.
    @State private var stepsFor: [String: Bool] = [:]
    @State private var drawer = false
    @State private var adding = false
    @State private var launcher = false
    @State private var flowers = false
    @State private var mixer = false
    @State private var arranger = false
    @State private var tuner = false
    @State private var radio = false
    @State private var noodle = false
    @State private var jam = false
    @State private var forge = false
    @State private var notebook = false
    @State private var importing: (String, Int)?
    @Environment(\.scenePhase) private var phase
    private let saver = Timer.publish(every: 8, on: .main, in: .common).autoconnect()

    var body: some View {
        let _ = m.tick
        let block = s.page
        ZStack(alignment: .bottom) {
            Look.night.ignoresSafeArea()
            VStack(spacing: 6) {
                topBar
                HStack(spacing: 6) {
                    rail
                    page(block)
                }
                ClipBar()
            }
            .padding(8)
            if tuner { TunerPanel { tuner = false }.frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top).padding(.top, 56) }
            if noodle { NoodlePanel(close: { noodle = false }, forge: { noodle = false; forge = true }).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top).padding(.top, 56) }
            if jam { JamPanel { jam = false }.frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top).padding(.top, 56) }
            if radio { RadioPanel { radio = false }.frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing).padding(.top, 56).padding(.trailing, 12) }
            Toast()
        }
        .onReceive(saver) { _ in IosSession.shared.saveProject() }
        .onChange(of: phase) { p in if p != .active { IosSession.shared.saveProject() } }
        .fullScreenCover(isPresented: $drawer) { SoundDrawer(block: block) { drawer = false; s.save() } }
        .fullScreenCover(isPresented: $adding) {
            BlockPicker(have: s.blockIds(), pick: { id in s.addBlock(id: id); adding = false }, cancel: { adding = false })
        }
        .fullScreenCover(isPresented: $launcher) { LauncherView { launcher = false } }
        .fullScreenCover(isPresented: $flowers) { FlowersView { flowers = false } }
        .fullScreenCover(isPresented: $mixer) { MixerView { mixer = false } }
        .fullScreenCover(isPresented: $arranger) { ArrangerView { arranger = false } }
        .fileImporter(isPresented: Binding(get: { importing != nil }, set: { if !$0 { importing = nil } }), allowedContentTypes: [.audio]) { r in
            if case .success(let url) = r, let t = importing { SoundFile.load(url, into: t.0, pad: t.1) }
            importing = nil
        }
        .fullScreenCover(isPresented: $forge) { ForgeView { forge = false } }
        .fullScreenCover(isPresented: $notebook) { NotebookView { notebook = false } }
        .sheet(item: Binding(get: { m.songFile.map { SongFile(url: $0) } }, set: { if $0 == nil { m.songFile = nil } })) { f in ShareSheet(items: [f.url]) }
    }

    private var topBar: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 5) {
                Key(title: "◀\u{FE0E}", color: Look.purple) { s.stop(); IosSession.shared.saveProject(); close() }
                Key(title: "▶\u{FE0E}", color: Look.green, on: s.playing) { s.play() }
                Key(title: "■\u{FE0E}", color: Look.red) { s.stop() }
                TimelineView(.periodic(from: .now, by: 0.1)) { _ in
                    Text(s.position()).font(Look.body(14)).foregroundColor(Look.ink).frame(width: 64, height: 38).plate(Look.faceD)
                }
                Stepper5(label: "BPM", value: "\(Int(s.bpm))") { d in s.setBpm(v: s.bpm + Float(d)) }.frame(width: 100)
                Key(title: "SOUND", color: Look.purple) { drawer = true }
                Key(title: "LAUNCHER", color: Look.green) { launcher = true }
                Key(title: "FLOWERS", color: Look.accent(2)) { flowers = true }
                Key(title: "MIXER", color: Look.accent(1)) { mixer = true }
                Key(title: "ARRANGE", color: Look.accent(4)) { s.stop(); arranger = true }
                Key(title: "TUNER", color: Look.accent(5), on: tuner) { tuner.toggle() }
                Key(title: "NOODLE", color: Look.accent(7), on: noodle || Noodle.shared.active) { noodle.toggle() }
                Key(title: "NOTES", color: Look.accent(3)) { notebook = true }
                Key(title: "RADIO", color: Look.accent(6), on: radio) { radio.toggle() }
                Key(title: "JAM", color: Look.accent(8), on: jam || Jam.shared.state == .connected) { jam.toggle() }
                Key(title: "↶", color: Look.purple) { s.undo() }
                Key(title: "↷", color: Look.purple) { s.redo() }
                if MidiIn.shared.sources > 0 { Text("MIDI").font(Look.body(12)).foregroundColor(Look.green) }
                Text(project).font(Look.body(13)).foregroundColor(Look.hi).lineLimit(1)
            }
        }
    }

    /// The session's blocks down the left; + adds one (up to six); hold one to move it or take it out.
    private var rail: some View {
        ScrollView(showsIndicators: false) {
            VStack(spacing: 4) {
                let ids = s.blockIds()
                ForEach(Array(ids.enumerated()), id: \.element) { k, id in
                    Key(title: "     " + s.engineTitle(id: id), color: Look.accent(k), on: id == s.page, minWidth: 112) { s.select(id: id) }
                        .overlay(alignment: .leading) { BlockIcon(id: id).frame(width: 24, height: 24).padding(.leading, 6).allowsHitTesting(false) }
                        .contextMenu {
                            if k > 0 { Button("Move up") { s.moveBlock(id: id, to: Int32(k - 1)) } }
                            if k < ids.count - 1 { Button("Move down") { s.moveBlock(id: id, to: Int32(k + 1)) } }
                            if ids.count > 1 { Button("Take \(s.engineTitle(id: id)) out", role: .destructive) { s.removeBlock(id: id) } }
                        }
                }
                if ids.count < 6 { Key(title: "+", color: Look.green, minWidth: 112) { adding = true } }
            }
        }
        .frame(width: 120)
    }

    /// The block in front, laid out as on Android: Hollows and Minds have their own pages; Pickup its pads;
    /// a melodic block the XY pad, the chord buttons and the strum pad, or (Steps) its step sequencer in
    /// place of the chords and the strum pad (samplers keep their chords, with Load and Mic above them).
    @ViewBuilder private func page(_ block: String) -> some View {
        let st = IosStudio.shared
        if block == "hollows" { HollowsPage() }
        else if block == "minds" { MindsPage() }
        else if IosAudio.shared.isPads(id: block) {
            XYPad(block: block).aspectRatio(1, contentMode: .fit)
            PadGrid(block: block) { pad in importing = ("pickup", pad) }
        } else {
            let hasSeq = st.hasNoteSeq(id: block)
            let showSteps = hasSeq && (stepsFor[block] ?? st.seqOn(id: block))
            let sampler = st.isSampler(id: block)
            XYPad(block: block).aspectRatio(1, contentMode: .fit)
            if !(showSteps && !sampler) {
                VStack(spacing: 4) {
                    if sampler { samplerKeys(block) }
                    ChordColumn { if hasSeq && (!showSteps || sampler) { seqKeys(block, showSteps) } }
                }
                .frame(width: min(226, max(190, UIScreen.main.bounds.width * 0.25)))
            }
            if showSteps { SeqPanel(block: block) { if !sampler { seqKeys(block, showSteps) } } }
            else { StrumPad() }
        }
    }

    /// Seq (the step sequencer plays the chord you hold), Latch (keeps it going) and Steps / Strum (which
    /// one is in view): under the chords, or along the sequencer's top while it's in view.
    @ViewBuilder private func seqKeys(_ block: String, _ showing: Bool) -> some View {
        let st = IosStudio.shared
        Key(title: "Seq", color: Look.green, on: st.seqOn(id: block), minWidth: 50) {
            let on = !st.seqOn(id: block); st.setSeqOn(id: block, on: on); if on { stepsFor[block] = true }; s.save(); m.refresh()
        }
        Key(title: "Latch", color: Look.yellow, on: st.latch(id: block), minWidth: 56) { st.setLatch(id: block, on: !st.latch(id: block)); s.save(); m.refresh() }
        Key(title: showing ? "Strum" : "Steps", color: Look.purple, minWidth: 60) { stepsFor[block] = !showing }
    }

    /// Reflections and Leaves: their sound from a file, or from the microphone.
    private func samplerKeys(_ block: String) -> some View {
        HStack(spacing: 4) {
            Key(title: MicIn.shared.recordingSample ? "■ Stop" : "● Mic", color: Look.red, on: MicIn.shared.recordingSample, wide: true) {
                if MicIn.shared.recordingSample { MicIn.shared.stopSample() }
                else { MicIn.shared.startSample { d in SoundFile.set(d, block: block, pad: -1, name: "Mic take") }; m.say("Recording: tap ■ STOP when you're done") }
                m.refresh()
            }
            Key(title: "Load", color: Look.green, wide: true) { importing = (block, -1) }
        }
    }
}

struct SongFile: Identifiable { let url: URL; var id: String { url.path } }
/// Shares (or saves to Files) a recorded song.
struct ShareSheet: UIViewControllerRepresentable {
    let items: [Any]
    func makeUIViewController(context: Context) -> UIActivityViewController { UIActivityViewController(activityItems: items, applicationActivities: nil) }
    func updateUIViewController(_ c: UIActivityViewController, context: Context) {}
}

/// The XY pad: drag to move the block's two chosen settings (they follow your finger as it moves). Tap
/// "X …" or "Y …" to choose what that axis plays. Hollows' pad is a bare tree in a swamp at night, and its
/// cursor a little ghost.
struct XYPad: View {
    let block: String
    private let audio = IosAudio.shared
    private let st = IosStudio.shared
    @ObservedObject private var m = StudioModel.shared
    var body: some View {
        let _ = m.tick
        let swamp = block == "hollows"
        let labelColor = swamp ? HollowsLook.white : Look.hi
        GeometryReader { geo in
            TimelineView(.animation) { tl in
                let t = tl.date.timeIntervalSinceReferenceDate
                let w = geo.size.width, h = geo.size.height
                let x = CGFloat(audio.xyX(id: block)), y = CGFloat(audio.xyY(id: block))
                let px = 4 + (w - 8) * x, py = 4 + (h - 8) * (1 - y)
                ZStack(alignment: .topLeading) {
                    Canvas { ctx, size in
                        if swamp { SwampScene.draw(ctx, size, t: t, x: x) } else { plain(ctx, size) }
                        if !swamp {
                            ctx.fill(Path(CGRect(x: px - 9, y: py - 9, width: 18, height: 18)), with: .color(Look.ink))
                            ctx.fill(Path(CGRect(x: px - 7, y: py - 7, width: 14, height: 14)), with: .color(Look.yellow))
                            ctx.fill(Path(CGRect(x: px - 7, y: py - 7, width: 5, height: 5)), with: .color(.white))
                        } else {
                            // a faint yellow glow under the ghost
                            ctx.fill(Path(ellipseIn: CGRect(x: px - 22, y: py - 22, width: 44, height: 44)), with: .color(HollowsLook.yel.opacity(0.16)))
                        }
                    }
                    if swamp {
                        // the cursor: the Hollows ghost, bobbing and turning now and then
                        let bob = CGFloat(sin(t * 3.1)) * 3
                        BlockIcon(id: "hollows").frame(width: 30, height: 30)
                            .scaleEffect(x: sin(t * 0.7) < 0 ? -1 : 1, y: 1)
                            .opacity(0.92)
                            .position(x: px, y: py + bob)
                            .allowsHitTesting(false)
                    }
                }
            }
            .overlay(alignment: .bottomLeading) { axisMenu("xyX", "X  " + audio.xyXName(id: block), labelColor) }
            .overlay(alignment: .topLeading) { axisMenu("xyY", "Y  " + audio.xyYName(id: block), labelColor) }
            .gesture(DragGesture(minimumDistance: 0)
                .onChanged { v in audio.setXy(id: block, x: Float(v.location.x / geo.size.width), y: Float(1 - v.location.y / geo.size.height), touching: true) }
                .onEnded { v in audio.setXy(id: block, x: Float(v.location.x / geo.size.width), y: Float(1 - v.location.y / geo.size.height), touching: false); m.s.save() })
        }
    }

    /// An axis' name: tap it to choose what it plays.
    private func axisMenu(_ pid: String, _ text: String, _ color: Color) -> some View {
        Menu {
            ForEach(Array(st.paramChoices(id: block, pid: pid).enumerated()), id: \.offset) { i, n in
                Button(n) { st.setParamIndex(id: block, pid: pid, i: Int32(i)); m.s.save(); m.refresh() }
            }
        } label: { Text(text + " ▾").font(Look.body(12)).foregroundColor(color).padding(8) }
    }

    private func plain(_ ctx: GraphicsContext, _ size: CGSize) {
        let w = size.width, h = size.height
        ctx.fill(Path(CGRect(origin: .zero, size: size)), with: .color(Look.ink))
        ctx.fill(Path(CGRect(x: 4, y: 4, width: w - 8, height: h - 8)), with: .color(Color(red: 0.16, green: 0.17, blue: 0.27)))
        for k in 1..<8 {
            let f = CGFloat(k) / 8
            ctx.fill(Path(CGRect(x: 4 + (w - 8) * f, y: 4, width: 1, height: h - 8)), with: .color(.white.opacity(0.07)))
            ctx.fill(Path(CGRect(x: 4, y: 4 + (h - 8) * f, width: w - 8, height: 1)), with: .color(.white.opacity(0.07)))
        }
    }
}

/// Hollows' XY pad, as on Android: a dead tree standing in still water under a yellow moon, stars, the far
/// bank, the moon's broken reflection, and reeds that sway with X.
enum SwampScene {
    private struct Seg { let x0, y0, x1, y1, th: CGFloat }
    private static var cache: (CGSize, [Seg])?
    private static func tree(_ w: CGFloat, _ h: CGFloat) -> [Seg] {
        if let c = cache, c.0 == CGSize(width: w, height: h) { return c.1 }
        var segs: [Seg] = []
        var seed: UInt64 = 23
        func rnd() -> CGFloat { seed = seed &* 6364136223846793005 &+ 1442695040888963407; return CGFloat((seed >> 33) % 10000) / 10000 }
        func branch(_ x: CGFloat, _ y: CGFloat, _ ang: CGFloat, _ len: CGFloat, _ th: CGFloat, _ depth: Int) {
            let x2 = x + cos(ang) * len, y2 = y + sin(ang) * len
            segs.append(Seg(x0: x, y0: y, x1: x2, y1: y2, th: th))
            guard depth < 4 else { return }
            let kids = depth == 0 ? 3 : 2
            for k in 0..<kids {
                let f = 0.55 + 0.4 * (CGFloat(k) + rnd() * 0.6) / CGFloat(kids)
                let side: CGFloat = (k + depth) % 2 == 0 ? -1 : 1
                branch(x + (x2 - x) * f, y + (y2 - y) * f, ang + side * (0.35 + rnd() * 0.6), len * (0.5 + rnd() * 0.2), max(1, th * 0.62), depth + 1)
            }
        }
        branch(w * 0.36, h * 0.68, -1.45, h * 0.36, 4, 0)
        cache = (CGSize(width: w, height: h), segs)
        return segs
    }

    static func draw(_ ctx: GraphicsContext, _ size: CGSize, t: Double, x: CGFloat) {
        let w = size.width, h = size.height, g: CGFloat = 2
        let water = h * 0.66
        // night sky, a little lighter at the horizon, and stars
        let bands: [Color] = [Color(white: 0.043), Color(white: 0.07), Color(white: 0.1), Color(white: 0.14)]
        for (i, c) in bands.enumerated() { ctx.fill(Path(CGRect(x: 0, y: water * CGFloat(i) / 4, width: w, height: water / 4 + 1)), with: .color(c)) }
        for k in 0..<26 {
            let sx = CGFloat((k * 131) % 97) / 97 * w, sy = CGFloat((k * 71) % 53) / 53 * water * 0.8
            if (t * 2 + Double(k)).truncatingRemainder(dividingBy: 7) > 0.4 { ctx.fill(Path(CGRect(x: sx, y: sy, width: g, height: g)), with: .color(k % 5 == 0 ? HollowsLook.yel : HollowsLook.white)) }
        }
        // the moon
        let mx = w * 0.74, my = h * 0.2, mr = min(w, h) * 0.09
        ctx.fill(Path(ellipseIn: CGRect(x: mx - mr - g, y: my - mr - g, width: (mr + g) * 2, height: (mr + g) * 2)), with: .color(HollowsLook.yelD))
        ctx.fill(Path(ellipseIn: CGRect(x: mx - mr, y: my - mr, width: mr * 2, height: mr * 2)), with: .color(HollowsLook.yel))
        ctx.fill(Path(CGRect(x: mx - mr * 0.3, y: my - mr * 0.2, width: mr * 0.2, height: mr * 0.2)), with: .color(HollowsLook.yelD))
        // the far bank
        var xx: CGFloat = 0
        while xx < w {
            let by = water - g * CGFloat(2 + Int(2 + sin(xx * 0.03) * 2 + sin(xx * 0.011 + 1) * 3))
            ctx.fill(Path(CGRect(x: xx, y: by, width: g, height: water - by)), with: .color(Color(white: 0.02))); xx += g
        }
        // the water: black, with the moon's broken reflection
        ctx.fill(Path(CGRect(x: 0, y: water, width: w, height: h - water)), with: .color(Color(white: 0.027)))
        for k in 0..<9 {
            let ry = water + g * CGFloat(2 + k * 3)
            if ry > h { break }
            let half = mr * (1 - CGFloat(k) * 0.08) * (0.6 + 0.4 * CGFloat(sin(t * 3 + Double(k))))
            let off = CGFloat(sin(t * 2.2 + Double(k) * 1.7)) * g
            ctx.fill(Path(CGRect(x: mx - half + off, y: ry, width: half * 2, height: g)), with: .color(k % 2 == 0 ? HollowsLook.yel : HollowsLook.yelD))
        }
        // the tree, black against the sky, and its reflection broken into lines
        for s in tree(w, h) {
            var p = Path(); p.move(to: CGPoint(x: s.x0, y: s.y0)); p.addLine(to: CGPoint(x: s.x1, y: s.y1))
            ctx.stroke(p, with: .color(.black), style: StrokeStyle(lineWidth: s.th * g, lineCap: .square))
            let r0 = water + (water - s.y0) * 0.55, r1 = water + (water - s.y1) * 0.55
            let wob = CGFloat(sin(t * 2 + Double(r0) * 0.05)) * g
            var q = Path(); q.move(to: CGPoint(x: s.x0 + wob, y: r0)); q.addLine(to: CGPoint(x: s.x1 + wob, y: r1))
            ctx.stroke(q, with: .color(Color(white: 0.165)), style: StrokeStyle(lineWidth: s.th * g, dash: [g, g]))
        }
        // reeds swaying with X
        for k in 0..<18 {
            let rx = CGFloat((k * 37) % 101) / 101 * w, tall = 0.5 + CGFloat((k * 53) % 47) / 94
            let top = water + (h - water) * 0.1 - tall * h * 0.12
            var p = Path(); p.move(to: CGPoint(x: rx, y: h))
            p.addQuadCurve(to: CGPoint(x: rx + (x - 0.5) * g * 6 + CGFloat(sin(t + Double(k))) * g, y: top), control: CGPoint(x: rx, y: (h + top) / 2))
            ctx.stroke(p, with: .color(Color(white: 0.12)), lineWidth: g)
        }
    }
}

/// Which chord button is held (the strum pad turns into that chord's strings while one is).
final class ChordHold: ObservableObject {
    static let shared = ChordHold()
    @Published var degree: Int?
}

/// The project's key, octave and scale, then a button per chord: hold to play (a running step
/// sequence follows the chord you hold instead). Under them 7th and ♫ (chord palettes), and the page's
/// own keys (Seq, Latch, Steps).
struct ChordColumn<Extra: View>: View {
    @ViewBuilder var extra: () -> Extra
    @ObservedObject private var m = StudioModel.shared
    @ObservedObject private var pe = PaletteEdit.shared
    private var s: Session { m.s }
    var body: some View {
        let _ = m.tick
        let names = s.scaleNames()
        VStack(spacing: 4) {
            HStack(spacing: 2) {
                Stepper5(label: "Key", value: s.keyRootName()) { d in s.setKey(root: s.root + Int32(d), scale: s.scale, seventh: s.seventh, octave: s.octave) }
                Stepper5(label: "Oct", value: "\(s.octave >= 0 ? "+" : "")\(s.octave)") { d in s.setKey(root: s.root, scale: s.scale, seventh: s.seventh, octave: s.octave + Int32(d)) }
            }
            Stepper5(label: "Scale", value: names[Int(s.scale) % max(1, names.count)]) { d in s.setKey(root: s.root, scale: s.scale + Int32(d), seventh: s.seventh, octave: s.octave) }
            ForEach(0..<Int(s.chordCount()), id: \.self) { d in ChordKey(degree: d) }
            HStack(spacing: 4) {
                Key(title: "7th", color: Look.purple, on: s.seventh, wide: true) { s.setKey(root: s.root, scale: s.scale, seventh: !s.seventh, octave: s.octave) }
                Key(title: pe.editing ? "✓ Done" : "♫", color: Look.yellow, on: pe.editing, wide: true) { if pe.editing { pe.editing = false } else { pe.menu = true } }
                    .sheet(isPresented: $pe.menu) { PaletteMenu() }
            }
            HStack(spacing: 4) { extra() }
        }
        .sheet(item: $pe.slot) { e in SlotEditor(index: e.id) }
    }
}

struct ChordKey: View {
    let degree: Int
    private var s: Session { StudioModel.shared.s }
    @State private var held = false
    var body: some View {
        let d = Int32(degree)
        HStack(spacing: 4) {
            Text(s.chordRoman(d: d)).font(Look.head(10)).foregroundColor(s.chordBorrowed(d: d) ? Look.yellow : Look.accent(degree)).fixedSize()
            Spacer(minLength: 2)
            // long chord names shrink to fit rather than being cut short
            Text(s.chordName(d: d)).font(Look.body(18)).lineLimit(1).minimumScaleFactor(0.3).foregroundColor(held ? .white : Look.ink)
        }
        .padding(.horizontal, 10)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .plate(held ? Look.accent(degree) : Look.face)
        .gesture(DragGesture(minimumDistance: 0)
            .onChanged { _ in
                if PaletteEdit.shared.editing { if !held { held = true; PaletteEdit.shared.slot = SlotId(id: degree) }; return }
                if !held { held = true; s.chordOn(degree: d, keyBase: Int32(0x1000_0000) + d * 8, vel: 0.8); ChordHold.shared.degree = degree } }
            .onEnded { _ in
                held = false
                if !PaletteEdit.shared.editing { s.chordOff(keyBase: Int32(0x1000_0000) + d * 8); if ChordHold.shared.degree == degree { ChordHold.shared.degree = nil } }
            })
    }
}

/// Beside the chords: a keyboard of the scale's notes (three rows, the root highlighted; on a sampler the
/// note that plays the recording as it was is sky blue). Hold a chord and it becomes that chord's strings
/// (two or three octaves, never more than 16) to strum or pluck one at a time, over the chord still ringing.
struct StrumPad: View {
    @ObservedObject private var hold = ChordHold.shared
    var body: some View {
        if let d = hold.degree { StrumStrings(degree: d) } else { NoteTiles() }
    }
}

struct StrumStrings: View {
    let degree: Int
    private let st = IosStudio.shared
    private var s: Session { StudioModel.shared.s }
    @State private var ringing = Set<Int>()
    @State private var plucked = [Double](repeating: 0, count: 16)
    @State private var lastX: CGFloat?
    private var target: String { st.targetId() }

    private func strings() -> [Int] {
        let ch = st.chordNotes(d: Int32(degree)).map { Int(truncating: $0) }
        let octs = ch.count * 3 <= 16 ? [-12, 0, 12] : [0, 12]
        return Array(Set(octs.flatMap { o in ch.map { $0 + o } })).sorted().prefix(16).map { $0 }
    }
    private func pluck(_ i: Int, _ note: Int, _ vel: Float) {
        let key = Int32(0x1100_0000 + i)
        if ringing.contains(i) { s.noteOffId(id: target, key: key) }
        s.noteOnId(id: target, key: key, note: Int32(note), vel: vel); ringing.insert(i)
        if i < plucked.count { plucked[i] = Date().timeIntervalSinceReferenceDate }
    }
    private func release() { for i in ringing { s.noteOffId(id: target, key: Int32(0x1100_0000 + i)) }; ringing.removeAll() }

    var body: some View {
        let strs = strings()
        GeometryReader { geo in
            TimelineView(.animation) { tl in
                let now = tl.date.timeIntervalSinceReferenceDate
                Canvas { ctx, size in
                    let w = size.width, h = size.height
                    ctx.fill(Path(CGRect(origin: .zero, size: size)), with: .color(Look.ink))
                    ctx.draw(Text("Strum " + s.chordName(d: Int32(degree))).font(Look.body(15)).foregroundColor(Look.hi), at: CGPoint(x: w / 2, y: 14))
                    let sw = w / CGFloat(max(1, strs.count))
                    for (i, n) in strs.enumerated() {
                        let x = sw * (CGFloat(i) + 0.5)
                        let age = now - (i < plucked.count ? plucked[i] : 0)
                        let amp: CGFloat = age < 0.6 ? CGFloat(1 - age / 0.6) * 6 : 0
                        let col = Color(hue: Double((n * 7) % 12) / 12, saturation: 0.42, brightness: 0.98)
                        var p = Path(); var y: CGFloat = 30; p.move(to: CGPoint(x: x, y: y))
                        while y < h - 20 { y += 2; p.addLine(to: CGPoint(x: x + CGFloat(sin(Double(y) * 0.05 + now * 60)) * amp * CGFloat(sin(Double.pi * Double(y / h))), y: y)) }
                        ctx.stroke(p, with: .color(amp > 0 ? Look.hi : col), lineWidth: st.isRoot(n: Int32(n)) ? 3 : 1.5)
                        ctx.draw(Text(st.noteName(n: Int32(n))).font(Look.body(10)).foregroundColor(col), at: CGPoint(x: x, y: h - 9))
                    }
                }
            }
            .gesture(DragGesture(minimumDistance: 0)
                .onChanged { v in
                    let n = strs.count; guard n > 0 else { return }
                    let sw = geo.size.width / CGFloat(n)
                    let b = min(n - 1, max(0, Int(v.location.x / sw)))
                    if let lx = lastX {
                        let a = min(n - 1, max(0, Int(lx / sw)))
                        if a != b { for k in (b > a ? Array((a + 1)...b) : Array((b..<a).reversed())) { pluck(k, strs[k], 0.7) } }
                    } else { pluck(b, strs[b], 0.75) }
                    lastX = v.location.x
                }
                .onEnded { _ in lastX = nil })
        }
        .onChange(of: degree) { _ in release() }
        .onDisappear { release() }
    }
}

struct NoteTiles: View {
    @ObservedObject private var m = StudioModel.shared
    var body: some View {
        let _ = m.tick
        let st = IosStudio.shared
        let cols = max(1, Int(st.scaleSize()))
        VStack(spacing: 0) {
            ForEach(0..<3, id: \.self) { r in
                HStack(spacing: 0) {
                    ForEach(0..<cols, id: \.self) { c in NoteTile(index: c + (2 - r) * cols, odd: (c + r) % 2 == 1) }
                }
            }
        }
    }
}

struct NoteTile: View {
    let index: Int
    let odd: Bool
    @State private var down = false
    @State private var size = CGSize(width: 1, height: 1)
    var body: some View {
        let st = IosStudio.shared
        let note = Int(st.scaleNote(i: Int32(index)))
        let original = note == Int(st.originalNote(id: st.targetId()))
        let bg: Color = down ? Look.accent(1) : original ? Color(red: 0.56, green: 0.83, blue: 0.96) : st.isRoot(n: Int32(note)) ? Color(red: 0.96, green: 0.64, blue: 0.35) : odd ? Look.faceD : Look.face
        VStack(spacing: 0) {
            Text(st.noteName(n: Int32(note))).font(Look.body(15)).lineLimit(1).minimumScaleFactor(0.55)
            Text(original ? "original" : "\(note / 12 - 1)").font(Look.body(9)).lineLimit(1).minimumScaleFactor(0.5).foregroundColor(Look.deep)
        }
        .foregroundColor(down ? .white : Look.ink)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .plate(bg)
        .background(GeometryReader { g in Color.clear.onAppear { size = g.size }.onChange(of: g.size) { size = $0 } })
        .gesture(DragGesture(minimumDistance: 0)
            .onChanged { v in
                guard !down else { return }
                down = true
                StudioModel.shared.s.noteOnId(id: st.targetId(), key: Int32(0x1200_0000 + index), note: Int32(note), vel: Float(0.55 + 0.45 * min(1, max(0, v.startLocation.y / max(1, size.height)))))
            }
            .onEnded { _ in down = false; StudioModel.shared.s.noteOffId(id: st.targetId(), key: Int32(0x1200_0000 + index)) })
    }
}

/// Pickup's 16 pads, or Minds' and Hollows' eight drums: pad 1 bottom left, like the hardware. On
/// Pickup, hold a pad to load a sound into it, record one, chop it across the pads, or go back to the kit.
struct PadGrid: View {
    let block: String
    var load: (Int) -> Void = { _ in }
    @State private var second = false
    @State private var rec = IosStudio.shared.hollowsPadRec
    @State private var banks = false
    var body: some View {
        let n = (block == "minds" || block == "hollows") ? 8 : 16
        VStack(spacing: 6) {
            if block == "hollows" {
                // where you hit a pad sets how hard: the top is loud, the bottom soft
                HStack(spacing: 6) {
                    Text("Hit high for loud, low for soft").font(Look.body(12)).foregroundColor(Look.deep)
                    Spacer()
                    Key(title: "2ND HIT", color: Look.yellow, on: second) { second.toggle() }
                    Key(title: "● REC", color: Look.red, on: rec) { rec.toggle(); IosStudio.shared.hollowsPadRec = rec }
                }
            }
            if block == "pickup" {
                HStack(spacing: 6) {
                    Text("Hold a pad to load, record or chop").font(Look.body(12)).foregroundColor(Look.deep)
                    Spacer()
                    Key(title: "BANKS", color: Look.purple) { banks = true }
                }
            }
            ForEach((0..<(n / 4)).reversed(), id: \.self) { r in
                HStack(spacing: 6) { ForEach(0..<4, id: \.self) { c in Pad(block: block, index: r * 4 + c, load: load, second: second) } }
            }
        }
        .padding(8).plate(Look.faceD)
        .sheet(isPresented: $banks) { BanksSheet() }
    }
}

struct Pad: View {
    let block: String
    let index: Int
    let load: (Int) -> Void
    var second = false
    @State private var size = CGSize(width: 1, height: 1)
    @State private var lastVel: CGFloat = 0
    @ObservedObject private var m = StudioModel.shared
    @State private var down = false
    var body: some View {
        let _ = m.tick
        let name = block == "pickup" ? m.s.padName(i: Int32(index)) : IosAudio.shared.padName(id: block, i: Int32(index))
        VStack(alignment: .leading, spacing: 2) {
            HStack {
                Text("\(index + 1)").font(Look.head(9)).foregroundColor(Look.deep)
                Spacer()
                Rectangle().fill(Look.accent(index / 4)).frame(width: 9, height: 9).overlay(Rectangle().stroke(Look.ink, lineWidth: 1))
            }
            Spacer()
            Text(name).font(Look.body(12)).foregroundColor(down ? .white : Look.ink).lineLimit(1).minimumScaleFactor(0.6)
        }
        .padding(8)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .plate(down ? Look.accent(index / 4) : Look.face)
        .overlay(alignment: .trailing) {
            // how hard the last hit was (drum blocks)
            if down && block != "pickup" { Rectangle().fill(Color.white).frame(width: 5, height: max(4, (size.height - 12) * lastVel)).frame(maxHeight: .infinity, alignment: .bottom).padding(6) }
        }
        .background(GeometryReader { g in Color.clear.onAppear { size = g.size }.onChange(of: g.size) { size = $0 } })
        .gesture(DragGesture(minimumDistance: 0)
            .onChanged { v in
                guard !down else { return }
                down = true
                // drums: where the pad is hit sets the velocity (top loud, bottom soft)
                let vel: Float = block == "pickup" ? 0.9 : Float(max(0.05, min(1, 0.15 + 0.85 * (1 - v.startLocation.y / max(1, size.height)))))
                lastVel = CGFloat(vel)
                let note = (block == "hollows" && second ? 44 : 36) + index
                m.s.noteOnId(id: block, key: Int32(0x3200_0000 + index), note: Int32(note), vel: vel)
                if block == "hollows" { _ = IosStudio.shared.hollowsRecordPad(slot: Int32(index), vel: vel, second: second) }
            }
            .onEnded { _ in down = false; m.s.noteOffId(id: block, key: Int32(0x3200_0000 + index)) })
        .contextMenu {
            if block == "pickup" {
                Button("Load a sound…") { load(index) }
                Button(MicIn.shared.recordingSample ? "Stop recording" : "Record from the microphone") {
                    if MicIn.shared.recordingSample { MicIn.shared.stopSample() }
                    else { MicIn.shared.startSample { d in SoundFile.set(d, block: "pickup", pad: index, name: "Mic \(index + 1)") }; m.say("Recording into pad \(index + 1): hold the pad again and stop") }
                }
                Menu("Chop across the pads") {
                    Button("Equal slices") { m.s.chopPad(pad: Int32(index), how: "equal") }
                    Button("At each hit") { m.s.chopPad(pad: Int32(index), how: "hits") }
                    Button("By the beat") { m.s.chopPad(pad: Int32(index), how: "beat") }
                    Button("By half beats") { m.s.chopPad(pad: Int32(index), how: "half") }
                    Button("By the bar") { m.s.chopPad(pad: Int32(index), how: "bar") }
                }
                Button("Back to the kit (all pads)") { m.s.resetPickupKit() }
            }
        }
    }
}
