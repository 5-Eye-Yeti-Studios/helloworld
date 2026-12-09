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
    @State private var tutorial: Int?
    @State private var credits = false
    @State private var importing: (String, Int)?
    @Environment(\.scenePhase) private var phase
    private let saver = Timer.publish(every: 8, on: .main, in: .common).autoconnect()

    var body: some View {
        let _ = m.tick
        let block = s.page
        ZStack(alignment: .bottom) {
            // the studio is an old wood-grain projection TV console, as on Android
            Tv.wood.ignoresSafeArea()
            VStack(spacing: 6) {
                topBar
                HStack(spacing: 6) {
                    rail
                    page(block)
                }
                ClipBar { launcher = true }.padding(4).background(Tv.cloth)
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
        .fullScreenCover(isPresented: $credits) { CreditsView { credits = false } }
        .overlay { if let k = tutorial { TutorialView(page: k) { tutorial = nil } } }
        .onAppear {
            // the tour: once, the first time the studio opens (`-tutorial N` opens a page for the screenshot runs)
            let args = ProcessInfo.processInfo.arguments
            if let i = args.firstIndex(of: "-tutorial"), i + 1 < args.count, let k = Int(args[i + 1]) { tutorial = k }
            else if !args.contains("-studio") && !UserDefaults.standard.bool(forKey: "tutorialSeen") {
                UserDefaults.standard.set(true, forKey: "tutorialSeen"); tutorial = 0
            }
        }
        .sheet(item: Binding(get: { m.songFile.map { SongFile(url: $0) } }, set: { if $0 == nil { m.songFile = nil } })) { f in ShareSheet(items: [f.url]) }
    }

    /// Along the top, as on Android: back, play, stop, where the song is, the tempo, Sound, Noodle, the radio
    /// and the notebook; then ☰ at the top right (the Clip Launcher, Flowers, the mixer, arranging, the tuner,
    /// jamming, undo and redo, the tutorial, and credits & licences).
    private var topBar: some View {
        HStack(spacing: 5) {
            topKeys
            menu
        }
    }

    private var menu: some View {
        Menu {
            Button("➜ Clip Launcher") { launcher = true }
            Button("✿ Flowers") { flowers = true }
            Button("Mixer") { mixer = true }
            Button("Arrange") { s.stop(); arranger = true }
            Button(tuner ? "Hide the tuner" : "Tuner") { tuner.toggle() }
            Button(jam ? "Hide Jam" : "Jam (play together)") { jam.toggle() }
            Divider()
            Button("↶ Undo") { s.undo() }
            Button("↷ Redo") { s.redo() }
            Divider()
            Button("Tutorial") { tutorial = 0 }
            Button("Credits & licences") { credits = true }
        } label: {
            Text("☰").font(Look.body(18)).foregroundColor(Pal.brownD).frame(width: 46, height: 38).pixelBox(Pal.cream)
        }
    }

    private var topKeys: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 5) {
                Key(title: "◀\u{FE0E}", color: Pal.brown, minWidth: 40) { s.stop(); IosSession.shared.saveProject(); close() }
                Key(title: "▶\u{FE0E}", color: Pal.aqua, on: s.playing, minWidth: 40) { s.play() }
                Key(title: "■\u{FE0E}", color: Pal.brownL, minWidth: 40) { s.stop() }
                TimelineView(.periodic(from: .now, by: 0.1)) { _ in
                    Text(s.position()).font(Look.body(15)).foregroundColor(Pal.cream).frame(width: 78, height: 38).background(Color.black.opacity(0.85)).overlay(Rectangle().stroke(Pal.brownD, lineWidth: 2))
                }
                Stepper5(label: "BPM", value: "\(Int(s.bpm))") { d in s.setBpm(v: s.bpm + Float(d)) }.frame(width: 100)
                Key(title: "Sound", color: Pal.accent(s.page)) { drawer = true }
                Key(title: "NOODLE", color: Pal.aquaL, on: noodle || Noodle.shared.active) { noodle.toggle() }
                Key(title: "Radio", color: Pal.sun, on: radio) { radio.toggle() }
                Key(title: "Notes", color: Pal.paper) { notebook = true }
                if MidiIn.shared.sources > 0 { Text("MIDI").font(Look.body(12)).foregroundColor(Pal.cream) }
                Text(project).font(Look.body(13)).foregroundColor(Pal.cream).lineLimit(1)
            }
        }
    }

    /// The session's blocks down the left, as pictures (as on Android); + adds one (up to six); hold one to
    /// move it or take it out.
    private var rail: some View {
        ScrollView(showsIndicators: false) {
            VStack(spacing: 6) {
                let ids = s.blockIds()
                ForEach(Array(ids.enumerated()), id: \.element) { k, id in
                    let sel = id == s.page
                    BlockIcon(id: id).padding(9).frame(width: 60, height: 56).pixelBox(sel ? Pal.accent(id) : Pal.cream)
                        .contentShape(Rectangle())
                        .onTapGesture { s.select(id: id) }
                        .contextMenu {
                            Text(s.engineTitle(id: id))
                            if k > 0 { Button("Move up") { s.moveBlock(id: id, to: Int32(k - 1)) } }
                            if k < ids.count - 1 { Button("Move down") { s.moveBlock(id: id, to: Int32(k + 1)) } }
                            if ids.count > 1 { Button("Take \(s.engineTitle(id: id)) out", role: .destructive) { s.removeBlock(id: id) } }
                        }
                }
                if ids.count < 6 { Key(title: "+", color: Pal.green, minWidth: 60) { adding = true } }
                Key(title: "✿", color: Pal.orange, minWidth: 60) { flowers = true }
                Key(title: "➜", color: Pal.aqua, minWidth: 60) { launcher = true }
            }
            .padding(4)
        }
        .frame(width: 70)
        .background(Tv.cloth)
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
            VuMeter(block: block).frame(width: 30)
            PadGrid(block: block) { pad in importing = ("pickup", pad) }.aspectRatio(1, contentMode: .fit)
            if block == "pickup" { PickupSide { pad in importing = ("pickup", pad) } }
        } else {
            let hasSeq = st.hasNoteSeq(id: block)
            let showSteps = hasSeq && (stepsFor[block] ?? st.seqOn(id: block))
            let sampler = st.isSampler(id: block)
            XYPad(block: block).aspectRatio(1, contentMode: .fit)
            VuMeter(block: block).frame(width: 30)
            if !(showSteps && !sampler) {
                VStack(spacing: 4) {
                    if sampler { samplerKeys(block) }
                    ChordColumn { if hasSeq && (!showSteps || sampler) { seqKeys(block, showSteps, narrow: true) } }
                }
                .frame(width: min(226, max(190, UIScreen.main.bounds.width * 0.25)))
            }
            if showSteps { SeqPanel(block: block) { if !sampler { seqKeys(block, showSteps) } } }
            else { StrumPad() }
        }
    }

    /// Seq (the step sequencer plays the chord you hold), Latch (keeps it going) and Steps / Strum (which
    /// one is in view): under the chords, or along the sequencer's top while it's in view.
    /// Seq, Latch and Steps; `narrow` for the chord column's footer, where they share one row with 7th and ♫ (as on Android).
    @ViewBuilder private func seqKeys(_ block: String, _ showing: Bool, narrow: Bool = false) -> some View {
        let st = IosStudio.shared
        Key(title: "Seq", color: Pal.accent(block), on: st.seqOn(id: block), minWidth: 50, wide: narrow) {
            let on = !st.seqOn(id: block); st.setSeqOn(id: block, on: on); if on { stepsFor[block] = true }; s.save(); m.refresh()
        }
        Key(title: narrow ? "Ltch" : "Latch", color: Pal.sun, on: st.latch(id: block), minWidth: 56, wide: narrow) { st.setLatch(id: block, on: !st.latch(id: block)); s.save(); m.refresh() }
        Key(title: showing ? "Strum" : (narrow ? "Stp" : "Steps"), color: Pal.aqua, minWidth: 60, wide: narrow) { stepsFor[block] = !showing }
    }

    /// Reflections and Leaves: their sound from a file, or from the microphone.
    private func samplerKeys(_ block: String) -> some View {
        HStack(spacing: 4) {
            Key(title: MicIn.shared.recordingSample ? "■ Stop" : "● Mic", color: Pal.orangeD, on: MicIn.shared.recordingSample, wide: true) {
                if MicIn.shared.recordingSample { MicIn.shared.stopSample() }
                else { MicIn.shared.startSample { d in SoundFile.set(d, block: block, pad: -1, name: "Mic take") }; m.say("Recording: tap ■ STOP when you're done") }
                m.refresh()
            }
            Key(title: "Load", color: Pal.aqua, wide: true) { importing = (block, -1) }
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
        let scene = XyScene.forBlock(block)
        GeometryReader { geo in
            TimelineView(.animation) { tl in
                let t = tl.date.timeIntervalSinceReferenceDate
                let w = geo.size.width, h = geo.size.height
                let x = CGFloat(audio.xyX(id: block)), y = CGFloat(audio.xyY(id: block))
                let px = 4 + (w - 8) * x, py = 4 + (h - 8) * (1 - y)
                ZStack(alignment: .topLeading) {
                    Canvas { ctx, size in
                        if swamp { SwampScene.draw(ctx, size, t: t, x: x) }
                        else if let sc = scene { sc.draw(ctx, size, t: t, x: x, y: y, touching: audio.xyTouching(id: block)) }
                        else { SkyScene.draw(ctx, size, t: t, x: x, y: y) }
                        // the crosshair through the cursor
                        var k: CGFloat = 0
                        while k < size.height { ctx.fill(Path(CGRect(x: px, y: k, width: 2, height: 2)), with: .color(Pal.cream.opacity(0.3))); k += 6 }
                        k = 0
                        while k < size.width { ctx.fill(Path(CGRect(x: k, y: py, width: 2, height: 2)), with: .color(Pal.cream.opacity(0.3))); k += 6 }
                        if swamp { ctx.fill(Path(ellipseIn: CGRect(x: px - 22, y: py - 22, width: 44, height: 44)), with: .color(HollowsLook.yel.opacity(0.16))) }
                        // the pond's drop, the bee's spot, the truck key, or the tree's corner brackets
                        if let sc = scene { sc.marker(ctx, px, py, t: t) }
                        // the tube: scanlines and dim corners
                        var yy: CGFloat = 0
                        while yy < size.height { ctx.fill(Path(CGRect(x: 0, y: yy, width: size.width, height: 1)), with: .color(Color.black.opacity(0.1))); yy += 3 }
                        ctx.fill(Path(CGRect(origin: .zero, size: size)), with: .radialGradient(Gradient(stops: [.init(color: .clear, location: 0.55), .init(color: Color.black.opacity(0.19), location: 0.85), .init(color: Color.black.opacity(0.44), location: 1)]),
                                                                                                 center: CGPoint(x: size.width / 2, y: size.height / 2), startRadius: 0, endRadius: max(size.width, size.height) * 0.72))
                    }
                    // the cursor: a little cloud, or on Hollows the ghost, bobbing and turning now and then
                    let bob = swamp ? CGFloat(sin(t * 3.1)) * 3 : 0
                    if scene == nil {
                    BlockIcon(id: swamp ? "hollows" : block).frame(width: swamp ? 30 : 26, height: swamp ? 30 : 26)
                        .scaleEffect(x: swamp && sin(t * 0.7) < 0 ? -1 : 1, y: 1)
                        .position(x: px, y: py + bob)
                        .allowsHitTesting(false)
                    }
                }
                .clipShape(RoundedRectangle(cornerRadius: min(w, h) * 0.06 + 4))
                .padding(3)
                .background(RoundedRectangle(cornerRadius: 6).fill(Pal.bezel))
            }
            .overlay(alignment: .bottomLeading) { axisMenu("xyX") { "X ▾ " + audio.xyXName(id: block) + "  " + audio.xyXText(id: block) }.padding(8) }
            .overlay(alignment: .topLeading) { axisMenu("xyY") { "Y ▾ " + audio.xyYName(id: block) + "  " + audio.xyYText(id: block) }.padding(8) }
            .overlay(alignment: .topTrailing) {
                Text(st.xyStay(id: block) ? "STAY" : "HOME").font(Look.body(12)).foregroundColor(Pal.cream).padding(.horizontal, 6).frame(height: 20).background(Pal.osd).padding(8)
                    .onTapGesture {
                        st.setXyStay(id: block, on: !st.xyStay(id: block)); m.s.save(); m.refresh()
                        m.say(st.xyStay(id: block) ? "XY stays where you leave it" : "XY springs back home when you let go")
                    }
            }
            .gesture(DragGesture(minimumDistance: 0)
                .onChanged { v in scene?.touch(v.location.x, v.location.y, geo.size); audio.setXy(id: block, x: Float(v.location.x / geo.size.width), y: Float(1 - v.location.y / geo.size.height), touching: true) }
                .onEnded { v in audio.setXy(id: block, x: Float(v.location.x / geo.size.width), y: Float(1 - v.location.y / geo.size.height), touching: false); m.s.save() })
        }
    }

    /// An axis' name on the screen's display: tap it to choose what it plays.
    /// The axis tag: what the axis moves and its value now (kept fresh while you drag).
    private func axisMenu(_ pid: String, _ text: @escaping () -> String) -> some View {
        Menu {
            ForEach(Array(st.paramChoices(id: block, pid: pid).enumerated()), id: \.offset) { i, n in
                // a sequencer's length isn't a sound to play from the pad
                if n != "Steps" {
                    Button(n) { st.setParamIndex(id: block, pid: pid, i: Int32(i)); m.s.save(); m.refresh() }
                }
            }
        } label: {
            TimelineView(.periodic(from: .now, by: 0.1)) { _ in
                Text(text()).font(Look.body(12)).foregroundColor(Pal.cream).lineLimit(1).padding(.horizontal, 6).frame(height: 20).background(Pal.osd)
            }
        }
    }
}

/// The melodic blocks' XY pad picture, as on Android's Gusts: a pale sky in bands, clouds drifting faster
/// as Y rises, wind streaks, and the brown hills along the bottom.
enum SkyScene {
    static func draw(_ ctx: GraphicsContext, _ size: CGSize, t: Double, x: CGFloat, y: CGFloat) {
        let w = size.width, h = size.height, g: CGFloat = 2
        let bands: [UInt32] = [0x8FD9D1, 0x9FDED7, 0xB2E5DD, 0xC6EBE2, 0xDAF0E4, 0xF7EFDC]
        for (i, c) in bands.enumerated() { ctx.fill(Path(CGRect(x: 0, y: h * CGFloat(i) / 6, width: w, height: h / 6 + 1)), with: .color(Pal.rgb(c))) }
        let t = t.truncatingRemainder(dividingBy: 3600)
        let speed = 0.02 + Double(y) * 0.05
        for k in 0..<3 {
            let cx = CGFloat((Double(k) * 0.45 + t * speed * (0.6 + Double(k) * 0.2)).truncatingRemainder(dividingBy: 1.5) - 0.3) * w
            let cy = h * (0.12 + CGFloat(k) * 0.12)
            cloud(ctx, cx, cy, s: min(w, h) * 0.05)
        }
        for k in 0..<40 {
            let px = CGFloat((Double(k) * 0.618 + t * (0.05 + Double(x) * 0.1) * (0.5 + Double(k % 5) * 0.2)).truncatingRemainder(dividingBy: 1.1) - 0.05) * w
            let py = CGFloat((Double(k) * 0.371).truncatingRemainder(dividingBy: 1)) * h * 0.8 + CGFloat(sin(t * 1.3 + Double(k))) * 4
            ctx.fill(Path(CGRect(x: px - 6, y: py, width: 8, height: g)), with: .color(Pal.cream))
        }
        var xx: CGFloat = 0
        while xx < w {
            let y1 = h * 0.86 + CGFloat(sin(Double(xx) * 0.01 + 3)) * h * 0.04
            ctx.fill(Path(CGRect(x: xx, y: (y1 / g).rounded(.down) * g, width: g, height: h)), with: .color(Pal.brownL)); xx += g
        }
    }
    private static func cloud(_ ctx: GraphicsContext, _ x: CGFloat, _ y: CGFloat, s: CGFloat) {
        for (dx, dy, r) in [(0.0, 0.0, 1.0), (1.1, 0.25, 0.8), (-1.0, 0.3, 0.75), (0.4, -0.45, 0.8)] as [(CGFloat, CGFloat, CGFloat)] {
            let rr = s * r
            ctx.fill(Path(ellipseIn: CGRect(x: x + dx * s - rr - 2, y: y + dy * s - rr - 2, width: rr * 2 + 4, height: rr * 2 + 4)), with: .color(Pal.aquaD))
        }
        for (dx, dy, r) in [(0.0, 0.0, 1.0), (1.1, 0.25, 0.8), (-1.0, 0.3, 0.75), (0.4, -0.45, 0.8)] as [(CGFloat, CGFloat, CGFloat)] {
            let rr = s * r
            ctx.fill(Path(ellipseIn: CGRect(x: x + dx * s - rr, y: y + dy * s - rr, width: rr * 2, height: rr * 2)), with: .color(Pal.cream))
        }
    }
}

/// The block's level on an old radio's edgewise VU meter (0 VU at −6 dBFS), with a peak lamp.
struct VuMeter: View {
    let block: String
    @State private var shown: Double = -22
    @State private var peakUntil = Date.distantPast
    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 30)) { tl in
            Canvas { ctx, size in
                let lo = -22.0, hi = 4.0
                let w = size.width, h = size.height
                let bez = CGRect(x: 1, y: 3, width: w - 2, height: h - 6)
                ctx.fill(Path(roundedRect: bez, cornerRadius: 8), with: .linearGradient(Gradient(colors: [Color(white: 0.93), Color(white: 0.67), Color(white: 0.86)]), startPoint: CGPoint(x: 0, y: bez.minY), endPoint: CGPoint(x: 0, y: bez.maxY)))
                ctx.fill(Path(roundedRect: bez.insetBy(dx: 3, dy: 3), cornerRadius: 6), with: .color(Pal.rgb(0x1A1714)))
                let lamp = tl.date < peakUntil
                ctx.fill(Path(ellipseIn: CGRect(x: w / 2 - 4, y: bez.minY + 8, width: 8, height: 8)), with: .color(lamp ? Pal.rgb(0xFF4A3A) : Pal.rgb(0x4A2220)))
                ctx.draw(Text("VU").font(Look.head(7)).foregroundColor(Pal.rgb(0xE9C77A)), at: CGPoint(x: w / 2, y: bez.maxY - 10))
                let win = CGRect(x: bez.minX + 4, y: bez.minY + 22, width: bez.width - 8, height: bez.height - 46)
                ctx.fill(Path(win), with: .linearGradient(Gradient(colors: [Pal.rgb(0xE9C77A), Pal.rgb(0xFFE9B0), Pal.rgb(0xE9C77A)]), startPoint: CGPoint(x: win.minX, y: 0), endPoint: CGPoint(x: win.maxX, y: 0)))
                func yFor(_ db: Double) -> CGFloat { win.maxY - 6 - (win.height - 12) * CGFloat(min(1, max(0, (db - lo) / (hi - lo)))) }
                ctx.fill(Path(CGRect(x: win.minX, y: win.minY, width: win.width, height: yFor(0) - win.minY)), with: .color(Pal.rgb(0xC8342C).opacity(0.33)))
                for mk in [-20, -10, -7, -5, -3, -1, 0, 1, 2, 3] {
                    let yy = yFor(Double(mk)), red = mk > 0, major = [-20, -10, -5, 0, 3].contains(mk)
                    let col = red ? Pal.rgb(0xB02A22) : Pal.rgb(0x3A2A18)
                    ctx.fill(Path(CGRect(x: win.minX, y: yy - 0.6, width: win.width * (major ? 0.32 : 0.2), height: 1.2)), with: .color(col))
                    if major && win.width > 14 { ctx.draw(Text(mk > 0 ? "+\(mk)" : "\(mk)").font(Look.head(min(6, win.width * 0.3))).foregroundColor(col), at: CGPoint(x: win.midX + win.width * 0.18, y: yy)) }
                }
                let ny = yFor(shown)
                ctx.fill(Path(CGRect(x: win.minX, y: ny + 1.5, width: win.width, height: 1)), with: .color(Color.black.opacity(0.2)))
                ctx.fill(Path(CGRect(x: win.minX, y: ny - 0.8, width: win.width, height: 1.6)), with: .color(Pal.rgb(0x141210)))
                ctx.fill(Path(CGRect(x: win.maxX - win.width * 0.22, y: ny - 0.8, width: win.width * 0.22, height: 1.6)), with: .color(Pal.rgb(0xC8342C)))
            }
            .onChange(of: tl.date) { _ in
                let lin = Double(IosStudio.shared.meter(id: block))
                let vu = lin < 1e-5 ? -22 : 20 * log10(lin) + 6
                shown += (min(4, max(-22, vu)) - shown) * (vu > shown ? 0.24 : 0.1)
                if vu >= 1 { peakUntil = Date().addingTimeInterval(0.9) }
            }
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
            // key, octave and scale share one slim row, as on Android, so the chords get the room
            GeometryReader { g in
                let w = g.size.width - 4
                HStack(spacing: 2) {
                    Stepper5(label: "Key", value: s.keyRootName(), step: { d in s.setKey(root: s.root + Int32(d), scale: s.scale, seventh: s.seventh, octave: s.octave) }, compact: true)
                        .frame(width: w * 0.24)
                    Stepper5(label: "Oct", value: "\(s.octave >= 0 ? "+" : "")\(s.octave)", step: { d in s.setKey(root: s.root, scale: s.scale, seventh: s.seventh, octave: s.octave + Int32(d)) }, compact: true)
                        .frame(width: w * 0.29)
                    Stepper5(label: "Scale", value: names[Int(s.scale) % max(1, names.count)], step: { d in s.setKey(root: s.root, scale: s.scale + Int32(d), seventh: s.seventh, octave: s.octave) }, compact: true)
                        .frame(width: w * 0.47)
                }
            }
            .frame(height: 34)
            ForEach(0..<Int(s.chordCount()), id: \.self) { d in ChordKey(degree: d) }
            // 7th, ♫ and the sequencer's keys share the footer
            HStack(spacing: 3) {
                Key(title: "7th", color: Pal.aqua, on: s.seventh, wide: true) { s.setKey(root: s.root, scale: s.scale, seventh: !s.seventh, octave: s.octave) }
                Key(title: pe.editing ? "✓" : "♫", color: Pal.sun, on: pe.editing, wide: true) { if pe.editing { pe.editing = false } else { pe.menu = true } }
                    .sheet(isPresented: $pe.menu) { PaletteMenu() }
                extra()
            }
        }
        .sheet(item: $pe.slot) { e in SlotEditor(index: e.id) }
    }
}

struct ChordKey: View {
    let degree: Int
    private var s: Session { StudioModel.shared.s }
    @State private var held = false
    /// Held by the strings tab at the left end: the strum pad comes up for this chord, but it stays silent.
    @State private var quiet = false
    var body: some View {
        let d = Int32(degree)
        let accent = Pal.accent(IosStudio.shared.targetId())
        let lit = held && !quiet
        GeometryReader { g in
            let tabW = max(38, g.size.width * 0.2)
            HStack(spacing: 0) {
                // the strings tab: three little strings on a darker panel (lit while it holds the strum pad)
                ZStack {
                    Rectangle().fill(quiet ? accent : Pal.brownD.opacity(0.14))
                    HStack(spacing: 0) {
                        ForEach(0..<3, id: \.self) { _ in
                            Spacer(minLength: 0)
                            Rectangle().fill(quiet ? Pal.cream : Pal.brown).frame(width: 1.5).padding(.vertical, 5)
                        }
                        Spacer(minLength: 0)
                    }
                }
                .frame(width: tabW - 4)
                .overlay(Rectangle().fill(Pal.brownD.opacity(0.35)).frame(width: 2), alignment: .trailing)
                .padding(.vertical, 2).padding(.leading, 2)
                HStack(spacing: 4) {
                    Text(s.chordRoman(d: d)).font(Look.head(10)).foregroundColor(lit ? Pal.cream : (s.chordBorrowed(d: d) ? Pal.honey : Pal.brown)).fixedSize()
                    Spacer(minLength: 2)
                    // long chord names shrink to fit rather than being cut short
                    Text(s.chordName(d: d)).font(Look.body(18)).lineLimit(1).minimumScaleFactor(0.3).foregroundColor(lit ? Pal.textOn(accent) : Pal.brownD)
                }
                .padding(.horizontal, 8)
            }
            .frame(width: g.size.width, height: g.size.height)
            .pixelBox(lit ? accent : (degree % 2 == 0 ? Pal.cream : Pal.paper))
            .contentShape(Rectangle())
            .gesture(DragGesture(minimumDistance: 0)
                .onChanged { v in
                    if PaletteEdit.shared.editing { if !held { held = true; PaletteEdit.shared.slot = SlotId(id: degree) }; return }
                    if !held {
                        held = true
                        quiet = v.startLocation.x < tabW
                        if !quiet { s.chordOn(degree: d, keyBase: Int32(0x1000_0000) + d * 8, vel: Float(0.55 + 0.4 * min(1, max(0, v.startLocation.x / g.size.width)))) }
                        ChordHold.shared.degree = degree
                    } }
                .onEnded { _ in
                    held = false
                    if !PaletteEdit.shared.editing {
                        if !quiet { s.chordOff(keyBase: Int32(0x1000_0000) + d * 8) }
                        if ChordHold.shared.degree == degree { ChordHold.shared.degree = nil }
                    }
                    quiet = false
                })
        }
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
                    ctx.fill(Path(CGRect(origin: .zero, size: size)), with: .color(Pal.rgb(0x302A26)))
                    ctx.draw(Text("Strum " + s.chordName(d: Int32(degree))).font(Look.body(15)).foregroundColor(Pal.cream), at: CGPoint(x: w / 2, y: 14))
                    let sw = w / CGFloat(max(1, strs.count))
                    for (i, n) in strs.enumerated() {
                        let x = sw * (CGFloat(i) + 0.5)
                        let age = now - (i < plucked.count ? plucked[i] : 0)
                        let amp: CGFloat = age < 0.6 ? CGFloat(1 - age / 0.6) * 6 : 0
                        let col = Color(hue: Double((n * 7) % 12) / 12, saturation: 0.42, brightness: 0.98)
                        var p = Path(); var y: CGFloat = 30; p.move(to: CGPoint(x: x, y: y))
                        while y < h - 20 { y += 2; p.addLine(to: CGPoint(x: x + CGFloat(sin(Double(y) * 0.05 + now * 60)) * amp * CGFloat(sin(Double.pi * Double(y / h))), y: y)) }
                        ctx.stroke(p, with: .color(amp > 0 ? Pal.cream : col), lineWidth: st.isRoot(n: Int32(n)) ? 3 : 1.5)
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
        let bg: Color = down ? Pal.accent(st.targetId()) : original ? Pal.rgb(0x8FD3F4) : st.isRoot(n: Int32(note)) ? Pal.orangeL : odd ? Pal.paper : Pal.cream
        VStack(spacing: 0) {
            Text(st.noteName(n: Int32(note))).font(Look.body(15)).lineLimit(1).minimumScaleFactor(0.55)
            Text(original ? "original" : "\(note / 12 - 1)").font(Look.body(9)).lineLimit(1).minimumScaleFactor(0.5).foregroundColor(Pal.brown)
        }
        .foregroundColor(down ? Pal.cream : Pal.brownD)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .pixelBox(bg)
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
                    Text("Tap a pad to choose it; hold for more").font(Look.body(12)).foregroundColor(Look.deep)
                    Spacer()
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
    @ObservedObject private var sel = PickupSel.shared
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
        // the chosen Pickup pad (its knobs and pattern are beside the pads)
        .overlay(alignment: .bottom) { if block == "pickup" && sel.pad == index { Rectangle().fill(Pal.orange).frame(height: 3).padding(.horizontal, 4) } }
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
                if block == "pickup" && PickupSel.shared.pad != index { PickupSel.shared.pad = index }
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
