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
    @State private var steps = false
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
                    if steps {
                        if IosStudio.shared.isDrums(id: block) { DrumGrid(block: block) }
                        else if IosStudio.shared.hasNoteSeq(id: block) { NoteGrid(block: block) }
                        else { Text("This block has no step sequencer.").font(Look.body(16)).foregroundColor(Look.hi).frame(maxWidth: .infinity) }
                    } else {
                        VStack(spacing: 4) {
                            XYPad(block: block).aspectRatio(1, contentMode: .fit)
                            if block == "reflections" || block == "leaves" { samplerKeys(block) }
                        }
                        if IosAudio.shared.isPads(id: block) { PadGrid(block: block) { pad in importing = ("pickup", pad) } }
                        else { ChordColumn() }
                    }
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
                Key(title: steps ? "STEPS" : "PLAY", color: Look.yellow, on: steps) { steps.toggle() }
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

    /// Reflections and Leaves: their sound from a file, or from the microphone.
    private func samplerKeys(_ block: String) -> some View {
        HStack(spacing: 4) {
            Text(s.sampleName(blockId: block)).font(Look.body(12)).foregroundColor(Look.hi).lineLimit(1)
            Spacer()
            Key(title: "LOAD…", color: Look.purple) { importing = (block, -1) }
            Key(title: MicIn.shared.recordingSample ? "■ STOP" : "● MIC", color: Look.red, on: MicIn.shared.recordingSample) {
                if MicIn.shared.recordingSample { MicIn.shared.stopSample() }
                else { MicIn.shared.startSample { d in SoundFile.set(d, block: block, pad: -1, name: "Mic take") }; m.say("Recording: tap ■ STOP when you're done") }
                m.refresh()
            }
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

/// The XY pad: drag to move the block's two chosen parameters.
struct XYPad: View {
    let block: String
    private let audio = IosAudio.shared
    var body: some View {
        GeometryReader { geo in
            TimelineView(.animation) { _ in
                Canvas { ctx, size in
                    let w = size.width, h = size.height
                    ctx.fill(Path(CGRect(origin: .zero, size: size)), with: .color(Look.ink))
                    ctx.fill(Path(CGRect(x: 4, y: 4, width: w - 8, height: h - 8)), with: .color(Color(red: 0.16, green: 0.17, blue: 0.27)))
                    for k in 1..<8 {
                        let f = CGFloat(k) / 8
                        ctx.fill(Path(CGRect(x: 4 + (w - 8) * f, y: 4, width: 1, height: h - 8)), with: .color(.white.opacity(0.07)))
                        ctx.fill(Path(CGRect(x: 4, y: 4 + (h - 8) * f, width: w - 8, height: 1)), with: .color(.white.opacity(0.07)))
                    }
                    let x = CGFloat(audio.xyX(id: block)), y = CGFloat(audio.xyY(id: block))
                    let px = 4 + (w - 8) * x, py = 4 + (h - 8) * (1 - y)
                    ctx.fill(Path(CGRect(x: px - 9, y: py - 9, width: 18, height: 18)), with: .color(Look.ink))
                    ctx.fill(Path(CGRect(x: px - 7, y: py - 7, width: 14, height: 14)), with: .color(Look.yellow))
                    ctx.fill(Path(CGRect(x: px - 7, y: py - 7, width: 5, height: 5)), with: .color(.white))
                }
            }
            .overlay(alignment: .bottomLeading) { Text("X  " + audio.xyXName(id: block)).font(Look.body(12)).foregroundColor(Look.hi).padding(8) }
            .overlay(alignment: .topLeading) { Text("Y  " + audio.xyYName(id: block)).font(Look.body(12)).foregroundColor(Look.hi).padding(8) }
            .gesture(DragGesture(minimumDistance: 0)
                .onChanged { v in audio.setXy(id: block, x: Float(v.location.x / geo.size.width), y: Float(1 - v.location.y / geo.size.height), touching: true) }
                .onEnded { v in audio.setXy(id: block, x: Float(v.location.x / geo.size.width), y: Float(1 - v.location.y / geo.size.height), touching: false) })
        }
    }
}

/// The project's key, octave and scale, then a button per chord: hold to play (a running step
/// sequence follows the chord you hold instead).
struct ChordColumn: View {
    @ObservedObject private var m = StudioModel.shared
    @ObservedObject private var pe = PaletteEdit.shared
    private var s: Session { m.s }
    var body: some View {
        let _ = m.tick
        let names = s.scaleNames()
        VStack(spacing: 4) {
            HStack(spacing: 4) {
                Stepper5(label: "Key", value: s.keyRootName()) { d in s.setKey(root: s.root + Int32(d), scale: s.scale, seventh: s.seventh, octave: s.octave) }
                Stepper5(label: "Octave", value: "\(s.octave >= 0 ? "+" : "")\(s.octave)") { d in s.setKey(root: s.root, scale: s.scale, seventh: s.seventh, octave: s.octave + Int32(d)) }
                Stepper5(label: "Scale", value: names[Int(s.scale) % max(1, names.count)]) { d in s.setKey(root: s.root, scale: s.scale + Int32(d), seventh: s.seventh, octave: s.octave) }.frame(minWidth: 130)
            }
            ForEach(0..<Int(s.chordCount()), id: \.self) { d in ChordKey(degree: d) }
            HStack {
                Key(title: "7th", color: Look.purple, on: s.seventh) { s.setKey(root: s.root, scale: s.scale, seventh: !s.seventh, octave: s.octave) }
                Key(title: pe.editing ? "✓ DONE" : "♫", color: Look.yellow, on: pe.editing) { if pe.editing { pe.editing = false } else { pe.menu = true } }
                    .sheet(isPresented: $pe.menu) { PaletteMenu() }
                Spacer()
                Text(pe.editing ? "Tap a chord to change it" : "Plays " + s.engineTitle(id: s.target.id)).font(Look.body(11)).foregroundColor(Look.hi)
            }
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
        HStack {
            Text(s.chordRoman(d: d)).font(Look.head(10)).foregroundColor(s.chordBorrowed(d: d) ? Look.yellow : Look.accent(degree))
            Spacer()
            Text(s.chordName(d: d)).font(Look.body(18)).foregroundColor(held ? .white : Look.ink)
        }
        .padding(.horizontal, 12)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .plate(held ? Look.accent(degree) : Look.face)
        .gesture(DragGesture(minimumDistance: 0)
            .onChanged { _ in
                if PaletteEdit.shared.editing { if !held { held = true; PaletteEdit.shared.slot = SlotId(id: degree) }; return }
                if !held { held = true; s.chordOn(degree: d, keyBase: Int32(0x1000_0000) + d * 8, vel: 0.8) } }
            .onEnded { _ in held = false; if !PaletteEdit.shared.editing { s.chordOff(keyBase: Int32(0x1000_0000) + d * 8) } })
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
