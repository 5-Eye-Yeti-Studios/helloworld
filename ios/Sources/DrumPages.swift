import SwiftUI
import Shared

// The drum blocks' pages, laid out like the Android app's: Hollows (the swamp XY pad, the grid or the
// pads, and a side panel with the instrument's buttons) and Minds (the grid and a side panel).

/// Hollows' colours: black, white and yellow.
enum HollowsLook {
    static let yel = Color(red: 0.95, green: 0.82, blue: 0.18)
    static let yelD = Color(red: 0.72, green: 0.60, blue: 0.07)
    static let white = Color(red: 0.91, green: 0.91, blue: 0.89)
    static let cell = Color(white: 0.11)
    static let cellL = Color(white: 0.165)
    static let grey = Color(red: 0.55, green: 0.55, blue: 0.53)
    /** One colour per instrument row: yellows and whites. */
    static let rows: [Color] = [yel, white, Color(red: 0.79, green: 0.70, blue: 0.23), Color(red: 0.72, green: 0.72, blue: 0.71),
                                Color(red: 0.97, green: 0.90, blue: 0.54), grey, Color(red: 0.88, green: 0.75, blue: 0.13), Color(red: 0.82, green: 0.82, blue: 0.80)]
}

/// Minds' colours, the same as on Android: orange, aqua and cream on the TV cabinet's wood.
enum MindsLook {
    static func rgb(_ v: UInt32) -> Color { Color(red: Double((v >> 16) & 0xFF) / 255, green: Double((v >> 8) & 0xFF) / 255, blue: Double(v & 0xFF) / 255) }
    static let orange = rgb(0xE8742C), orangeL = rgb(0xF4A259), orangeD = rgb(0xB8521B)
    static let aqua = rgb(0x3FB8AF), aquaL = rgb(0x8FD9D1), cream = rgb(0xF7EFDC), sun = rgb(0xF6C26B)
    static let brownL = rgb(0xA8774C), brownD = rgb(0x3D2414)
    static let wood = rgb(0x6A4128), woodL = rgb(0x775032), woodDD = rgb(0x3E2414), cloth = rgb(0x302A26), clothD = rgb(0x262120)
    static let red = rgb(0xD8403C)
    /** One colour per drum row. */
    static let rows: [Color] = [orange, aqua, cream, aquaL, orangeL, brownL, rgb(0xD9A066), orangeD]
}

/// Plays a drum block's instrument once (to hear it while choosing or shaping it).
func hitDrum(_ block: String, _ i: Int, vel: Float = 0.85, alt: Bool = false) {
    let base: Int32 = block == "hollows" ? 0x1400_0000 : 0x1300_0000
    let note = (alt ? 44 : 36) + i
    IosAudio.shared.noteOn(id: block, key: base + Int32(i), note: Int32(note), vel: block == "minds" ? 0.9 : vel)
    IosAudio.shared.noteOff(id: block, key: base + Int32(i))
}

/// Which bar of a 16 / 32 / 48 / 64-step loop is on screen. While playing it follows the playhead,
/// unless you've turned to another bar yourself (tap the middle of "Bar" to follow again).
final class StepPaging: ObservableObject {
    @Published var page = 0
    @Published var follow = true
    @Published var tick = 0
    func count(_ len: Int) -> Int { max(1, (len + 15) / 16) }
    /** The first step on screen. */
    func first(len: Int, play: Int) -> Int {
        var p = page
        if follow && play >= 0 { p = play / 16 }
        return min(max(p, 0), count(len) - 1) * 16
    }
}

/// "Steps" (◀ ▶ take a bar away or add one; the middle lists 16, 32, 48 and 64) and "Bar" (which bar is
/// on screen; the middle follows the playhead again): the same pair on every step sequencer.
struct PagingBar: View {
    @ObservedObject var paging: StepPaging
    let len: () -> Int
    let play: () -> Int
    let setLen: (Int) -> Void
    var face: Color = Look.face
    @State private var choosing = false
    var body: some View {
        TimelineView(.periodic(from: .now, by: 0.25)) { _ in
            let n = len(), c = paging.count(n), f = paging.first(len: n, play: play())
            let _ = paging.tick
            HStack(spacing: 4) {
                Stepper5(label: "Steps", value: "\(n)", step: { d in setLen(min(64, max(16, n + d * 16))); paging.tick += 1 }, middle: { choosing = true }, face: face)
                Stepper5(label: "Bar", value: "\(f / 16 + 1)/\(c)" + (paging.follow ? " ▸" : ""), step: { d in
                    paging.follow = false; paging.page = ((f / 16 + d) % c + c) % c
                }, middle: { paging.follow.toggle() }, face: face)
            }
        }
        .confirmationDialog("Loop length", isPresented: $choosing, titleVisibility: .visible) {
            ForEach([16, 32, 48, 64], id: \.self) { k in Button("\(k) steps (\(k / 16) bar\(k > 16 ? "s" : ""))") { setLen(k); paging.tick += 1 } }
        }
    }
}

/// A knob for one setting: drag up (or right) to turn it up; a choice steps through its options with a
/// tap. Double-tap puts it back as it started.
struct ParamKnob: View {
    let block: String
    let pid: String
    var color: Color = Look.purple
    var tick: Int = 0
    var dark = false
    private let st = IosStudio.shared
    @State private var v: Float = 0
    @State private var shown = ""
    @State private var start: Float?
    @State private var lastTap = Date.distantPast

    var body: some View {
        let choices = st.paramChoices(id: block, pid: pid)
        VStack(spacing: 1) {
            Canvas { ctx, size in
                let r = min(size.width, size.height) / 2 - 1, c = CGPoint(x: size.width / 2, y: size.height / 2)
                func disc(_ rr: CGFloat) -> Path { Path(ellipseIn: CGRect(x: c.x - rr, y: c.y - rr, width: rr * 2, height: rr * 2)) }
                ctx.fill(disc(r), with: .color(Look.ink))
                ctx.fill(disc(r - 2), with: .color(dark ? Pal.cream : Look.face))
                var track = Path(); track.addArc(center: c, radius: r - 6, startAngle: .degrees(135), endAngle: .degrees(405), clockwise: false)
                ctx.stroke(track, with: .color(dark ? Pal.paper : Look.shade), lineWidth: 3)
                let end = 135 + 270 * Double(v)
                var arc = Path(); arc.addArc(center: c, radius: r - 6, startAngle: .degrees(135), endAngle: .degrees(end), clockwise: false)
                ctx.stroke(arc, with: .color(color), lineWidth: 3)
                let a = end * .pi / 180
                var line = Path(); line.move(to: c); line.addLine(to: CGPoint(x: c.x + cos(a) * (r - 9), y: c.y + sin(a) * (r - 9)))
                ctx.stroke(line, with: .color(dark ? Pal.brownD : Look.ink), lineWidth: 3)
            }
            .frame(width: 44, height: 44)
            Text(st.paramName(id: block, pid: pid)).font(Look.body(11)).foregroundColor(dark ? Pal.cream : Look.ink).lineLimit(1).minimumScaleFactor(0.55)
            Text(shown).font(Look.body(11)).foregroundColor(dark ? Pal.cream : Look.deep).lineLimit(1).minimumScaleFactor(0.55).padding(.horizontal, 4).background(dark ? Color.black.opacity(0.55) : .clear)
        }
        .frame(width: 66)
        .contentShape(Rectangle())
        .gesture(DragGesture(minimumDistance: 0)
            .onChanged { g in
                if start == nil { start = v }
                guard choices.isEmpty else { return }
                let n = max(0, min(1, (start ?? v) + Float(-g.translation.height / 150 + g.translation.width / 300)))
                st.setParamNorm(id: block, pid: pid, n: n); refresh()
            }
            .onEnded { g in
                defer { start = nil }
                let tap = abs(g.translation.height) < 6 && abs(g.translation.width) < 6
                guard tap else { return }
                if Date().timeIntervalSince(lastTap) < 0.3 { st.resetParam(id: block, pid: pid); refresh(); lastTap = .distantPast; return }
                lastTap = Date()
                if !choices.isEmpty {
                    st.setParamIndex(id: block, pid: pid, i: Int32((Int(st.paramIndex(id: block, pid: pid)) + 1) % choices.count)); refresh()
                }
            })
        .onAppear { refresh() }
        .onChange(of: tick) { _ in refresh() }
    }
    private func refresh() { v = st.paramNorm(id: block, pid: pid); shown = st.paramText(id: block, pid: pid) }
}

// ---------------------------------------------------------------------------------------------- Hollows

/// Hollows: the swamp XY pad, the step grid (or eight pads), and on the right Latch and Clear, Pads,
/// 2nd hit and ● Rec, the volume, swing and human feel knobs, and the chosen instrument's panel:
/// play it, shape its sound, copy it onto another, rename it.
struct HollowsPage: View {
    private let st = IosStudio.shared
    @ObservedObject private var m = StudioModel.shared
    @StateObject private var paging = StepPaging()
    @State private var selected = Int(IosStudio.shared.hollowsChosen)
    @State private var showPads = false
    @State private var second = false
    @State private var rec = IosStudio.shared.hollowsPadRec
    @State private var tick = 0
    @State private var design = false
    @State private var naming = false
    @State private var newName = ""

    var body: some View {
        let _ = m.tick
        GeometryReader { geo in
            HStack(spacing: 6) {
                XYPad(block: "hollows").frame(width: min(geo.size.height * 0.62, geo.size.width * 0.3), height: min(geo.size.height * 0.62, geo.size.width * 0.3))
                VuMeter(block: "hollows").frame(width: 24)
                VStack(spacing: 4) {
                    PagingBar(paging: paging, len: { Int(st.loopLength(id: "hollows")) }, play: { Int(st.playStep(id: "hollows")) },
                              setLen: { n in st.setLoopLength(id: "hollows", n: Int32(n)); m.s.save() }, face: HollowsLook.white)
                    if showPads { HollowsPads(selected: $selected, second: second) }
                    else { DrumGrid(block: "hollows", paging: paging, selected: $selected) }
                }
                side.frame(width: 214)
            }
        }
        .background(Color.black)
        .onAppear { if !st.seqOn(id: "hollows") { st.setSeqOn(id: "hollows", on: true) } }   // the sequencer is always on (an empty pattern plays nothing)
        .onChange(of: selected) { v in st.hollowsChosen = Int32(v) }
        .fullScreenCover(isPresented: $design) { HollowsSoundDesign(slot: $selected) { design = false; m.s.save(); tick += 1 } }
        .alert("Name", isPresented: $naming) {
            TextField("Name", text: $newName)
            Button("OK") { st.hollowsRename(slot: Int32(selected), name: newName); m.s.save(); tick += 1 }
            Button("Cancel", role: .cancel) {}
        }
    }

    private func key(_ t: String, on: Bool = false, _ go: @escaping () -> Void) -> Key {
        Key(title: t, color: HollowsLook.yel, on: on, wide: true, face: HollowsLook.white, litText: .black, action: go)
    }

    private var side: some View {
        let _ = tick
        let name = st.rowName(id: "hollows", r: Int32(selected))
        return VStack(spacing: 4) {
            HStack(spacing: 4) {
                key("Latch", on: st.latch(id: "hollows")) { st.setLatch(id: "hollows", on: !st.latch(id: "hollows")); m.s.save(); tick += 1 }
                key("Clear") { st.clearGrid(id: "hollows"); m.s.save(); tick += 1 }
            }
            HStack(spacing: 4) {
                key(showPads ? "Grid" : "Pads", on: showPads) { showPads.toggle() }
                key("2nd hit", on: second) { second.toggle() }
                key("● Rec", on: rec) {
                    rec.toggle(); st.hollowsPadRec = rec
                    // nothing playing: four clicks (a bar) first, then the pads record into the pattern
                    if rec && st.hollowsCountIn() { m.say("Count-in: 4 clicks, then play the pads") }
                }
            }
            HStack(spacing: 2) {
                ForEach(Array(st.pageKnobs(id: "hollows").enumerated()), id: \.offset) { k, pid in
                    ParamKnob(block: "hollows", pid: pid, color: k == 0 ? HollowsLook.yel : HollowsLook.white, tick: tick, dark: true)
                }
            }
            ScrollView(showsIndicators: false) {
                VStack(spacing: 4) {
                    Text("INSTRUMENT").font(Look.head(9)).foregroundColor(HollowsLook.yel).frame(maxWidth: .infinity, alignment: .leading)
                    key("▶\u{FE0E} " + name, on: true) { hitDrum("hollows", selected) }
                    key("Sound design…") { design = true }
                    Menu {
                        ForEach(0..<8, id: \.self) { i in
                            if i != selected {
                                Button("\(i + 1). " + st.rowName(id: "hollows", r: Int32(i))) {
                                    st.hollowsCopy(from: Int32(selected), to: Int32(i)); m.s.save()
                                    m.say(st.rowName(id: "hollows", r: Int32(i)) + " now sounds like " + name + " — shape it from there")
                                    selected = i; tick += 1; hitDrum("hollows", i)
                                }
                            }
                        }
                    } label: { keyLabel("Copy to…") }
                    key("Rename…") { newName = name; naming = true }
                }
                .padding(6)
                .background(Color(white: 0.08))
                .overlay(Rectangle().stroke(HollowsLook.yel, lineWidth: 2))
            }
        }
    }
}

/// A Menu's label drawn like a Hollows key.
func keyLabel(_ t: String, face: Color = HollowsLook.white) -> some View {
    Text(t).font(Look.body(15)).foregroundColor(Look.ink).lineLimit(1).minimumScaleFactor(0.6)
        .frame(maxWidth: .infinity, minHeight: 38).plate(face)
}

/// Eight pads (two rows of four, 1–4 on the bottom) for finger drumming. Where you hit a pad sets how
/// hard: near the top is loud, near the bottom soft. With 2nd hit on they play each instrument's second
/// hit; with ● Rec on (while playing) the hits go into the grid.
struct HollowsPads: View {
    @Binding var selected: Int
    let second: Bool
    var body: some View {
        VStack(spacing: 6) {
            ForEach([1, 0], id: \.self) { r in
                HStack(spacing: 6) { ForEach(0..<4, id: \.self) { c in HollowsPad(index: r * 4 + c, second: second, selected: $selected) } }
            }
        }
        .padding(6).background(Color.black)
    }
}

struct HollowsPad: View {
    let index: Int
    let second: Bool
    @Binding var selected: Int
    @ObservedObject private var m = StudioModel.shared
    @State private var down = false
    @State private var vel: CGFloat = 0
    @State private var size = CGSize(width: 1, height: 1)
    var body: some View {
        let st = IosStudio.shared
        let sel = index == selected
        ZStack {
            Rectangle().fill(down ? HollowsLook.rows[index] : HollowsLook.cellL)
            Rectangle().stroke(sel ? HollowsLook.yel : Color(white: 0.3), lineWidth: sel ? 3 : 2)
            VStack(spacing: 2) {
                Text(st.rowName(id: "hollows", r: Int32(index))).font(Look.body(13))
                if second { Text(st.hollowsAltName(slot: Int32(index))).font(Look.body(11)) }
            }
            .foregroundColor(down ? .black : HollowsLook.white).lineLimit(1).minimumScaleFactor(0.6).padding(4)
            if down { Rectangle().fill(HollowsLook.white).frame(width: 5, height: max(4, (size.height - 12) * vel)).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing).padding(6) }
        }
        .background(GeometryReader { g in Color.clear.onAppear { size = g.size }.onChange(of: g.size) { size = $0 } })
        .gesture(DragGesture(minimumDistance: 0)
            .onChanged { v in
                guard !down else { return }
                down = true
                let ve = Float(max(0.05, min(1, 0.15 + 0.85 * (1 - v.startLocation.y / max(1, size.height)))))
                vel = CGFloat(ve)
                m.s.noteOnId(id: "hollows", key: Int32(0x3200_0000 + index), note: Int32((second ? 44 : 36) + index), vel: ve)
                if st.hollowsRecordPad(slot: Int32(index), vel: ve, second: second) >= 0 { m.s.save() }
                if selected != index { selected = index }
            }
            .onEnded { _ in down = false; m.s.noteOffId(id: "hollows", key: Int32(0x3200_0000 + index)) })
    }
}

private let hollowsGroupHelp: [String: String] = [
    "Strike": "What hits it, how hard and where. Hit harder and it's harder and brighter too. The middle of a skin is deep and short; towards the edge it rings with more overtones. Second Hit is what a held step (or the button) plays: a rimshot, the bell of a ride, a choke…",
    "Body": "What it's made of. The bottom head and its tuning (a lower bottom head makes a tom bend down and sing), how much the shell rings, and for metal: how many overtones, how thick, and hammered or cast.",
    "Ring": "How long it rings, how long the highs last, muffling (a towel on it), pitch that falls as it settles, wash (a ride's roar that builds up hit after hit), hi-hat pairs and how open, and sympathy: it rings along with the rest of the kit.",
    "Tone A": "A drum synth's oscillator, so any pad can be any sound: a sine, triangle, saw, square, noise or a metallic cluster, at a pitch, with the pitch falling (a kick's boom), rising, wobbling or jumping at random, how far and how fast, then its attack, decay and colour (left darker, right thinner).",
    "Tone B": "A second oscillator, the same as Tone A: a tone plus noise makes a snare; two metal clusters make hats and cymbals.",
    "Mix": "Body Level: how much of the struck body you hear (all the way down for a pure drum synth). Tone Into Body: the tones play the body too, so it rings at its own pitches, like a tube or a string. Grit folds the sound; Crush makes it lo-fi.",
    "Heard": "Its level and place, how wide, and close mic to room: further away it sits back with the room's reflections.",
]

/// One Hollows instrument's sound in groups (what strikes it, its body, how it rings, its tones, the mix,
/// where it's heard), each explained. Instrument ▾ switches to another; the kit's own settings and the
/// effects are under SOUND.
struct HollowsSoundDesign: View {
    @Binding var slot: Int
    let done: () -> Void
    private let st = IosStudio.shared
    @State private var tick = 0
    var body: some View {
        let s32 = Int32(slot)
        let groups = st.hollowsGroups(slot: s32)
        ZStack {
            Look.night.ignoresSafeArea()
            VStack(alignment: .leading, spacing: 6) {
                HStack {
                    Text("HOLLOWS · " + st.rowName(id: "hollows", r: s32).uppercased()).font(Look.head(12)).foregroundColor(.white).lineLimit(1).minimumScaleFactor(0.6)
                    Spacer()
                    Key(title: "DONE", color: Look.green, on: true) { done() }
                }
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 4) {
                        Menu {
                            ForEach(0..<8, id: \.self) { i in
                                Button("\(i + 1). " + st.rowName(id: "hollows", r: Int32(i)) + " (" + st.hollowsModels()[Int(st.hollowsModel(slot: Int32(i)))].components(separatedBy: " — ")[0].lowercased() + ")") { slot = i; tick += 1; hitDrum("hollows", i) }
                            }
                        } label: { menuKey("Instrument ▾", Look.yellow) }
                        Key(title: "Hit it", color: Look.yellow) { hitDrum("hollows", slot) }
                        Key(title: "2nd hit", color: Look.accent(0)) { hitDrum("hollows", slot, alt: true) }
                        Menu {
                            ForEach(Array(st.hollowsModels().enumerated()), id: \.offset) { k, n in Button(n) { st.hollowsSetModel(slot: s32, m: Int32(k)); tick += 1; hitDrum("hollows", slot) } }
                        } label: { menuKey("Is a…", Look.accent(3)) }
                        Menu {
                            ForEach(Array(st.hollowsRecipes().enumerated()), id: \.offset) { r, n in Button(n) { st.hollowsApplyRecipe(slot: s32, r: Int32(r)); tick += 1; hitDrum("hollows", slot) } }
                        } label: { menuKey("Make it a…", Look.accent(2)) }
                    }
                }
                ScrollView {
                    VStack(alignment: .leading, spacing: 8) {
                        Text(st.hollowsModelName(slot: s32) + ". Character: " + st.hollowsCharacter(slot: s32) + " Every hit lands on what's still ringing, so a ride played fast builds up a wash and the next hit sounds different.")
                            .font(Look.body(14)).foregroundColor(Look.hi)
                        ForEach(Array(groups.enumerated()), id: \.offset) { g, name in
                            VStack(alignment: .leading, spacing: 4) {
                                Text(name.uppercased()).font(Look.head(10)).foregroundColor(Look.accent(g + 3))
                                Text(hollowsGroupHelp[name] ?? "").font(Look.body(13)).foregroundColor(Look.ink)
                                LazyVGrid(columns: [GridItem(.adaptive(minimum: 68), spacing: 4)], spacing: 6) {
                                    ForEach(st.hollowsGroupParams(slot: s32, g: Int32(g)), id: \.self) { pid in ParamKnob(block: "hollows", pid: pid, color: Look.accent(g * 2), tick: tick) }
                                }
                            }
                            .padding(10).plate()
                        }
                    }
                }
            }
            .padding(12)
        }
    }
}

/// A Menu's label drawn like a console key.
func menuKey(_ t: String, _ color: Color) -> some View {
    Text(t).font(Look.body(15)).foregroundColor(Look.ink).lineLimit(1).padding(.horizontal, 10).frame(minHeight: 38)
        .plate(Look.face).overlay(Rectangle().fill(color).frame(height: 3).padding(.horizontal, 6), alignment: .bottom)
}

// ---------------------------------------------------------------------------------------------- Minds

/// Minds: the step grid, and on the right the sequencer and Latch, the generative layer (how much, a
/// new one, keep it, clear), volume and swing, and the chosen drum: play it, shape its sound.
struct MindsPage: View {
    private let st = IosStudio.shared
    @ObservedObject private var m = StudioModel.shared
    @StateObject private var paging = StepPaging()
    @State private var selected = 0
    @State private var tick = 0
    @State private var design = false

    var body: some View {
        let _ = m.tick
        HStack(spacing: 6) {
            VStack(spacing: 4) {
                PagingBar(paging: paging, len: { Int(st.loopLength(id: "minds")) }, play: { Int(st.playStep(id: "minds")) },
                          setLen: { n in st.setLoopLength(id: "minds", n: Int32(n)); m.s.save() })
                DrumGrid(block: "minds", paging: paging, selected: $selected)
            }
            side.frame(width: 250)
        }
        .fullScreenCover(isPresented: $design) { MindsSoundDesign(start: selected) { d in if d < 8 { selected = d }; design = false; m.s.save(); tick += 1 } }
    }

    private var side: some View {
        let _ = tick
        let on = st.seqOn(id: "minds")
        let knobs = st.pageKnobs(id: "minds")
        return VStack(spacing: 4) {
            HStack(spacing: 4) {
                Key(title: on ? "Sequencer ON" : "Sequencer OFF", color: MindsLook.orange, on: on, wide: true) { st.setSeqOn(id: "minds", on: !on); m.s.save(); tick += 1 }
                Key(title: "Latch", color: MindsLook.sun, on: st.latch(id: "minds"), minWidth: 70) { st.setLatch(id: "minds", on: !st.latch(id: "minds")); m.s.save(); tick += 1 }
            }
            HStack(spacing: 4) {
                if let g = knobs.first { ParamKnob(block: "minds", pid: g, color: MindsLook.orange, tick: tick, dark: true) }
                VStack(spacing: 4) {
                    Key(title: "New layer", color: MindsLook.aqua, wide: true) { st.mindsNewLayer(); m.s.save(); tick += 1 }
                    HStack(spacing: 4) {
                        Key(title: "Keep", color: MindsLook.aqua, wide: true) { st.mindsKeep(); m.s.save(); tick += 1 }
                        Key(title: "Clear", wide: true) { st.clearGrid(id: "minds"); m.s.save(); tick += 1 }
                    }
                }
            }
            HStack(spacing: 4) { ForEach(Array(knobs.dropFirst().enumerated()), id: \.offset) { k, pid in ParamKnob(block: "minds", pid: pid, color: k == 0 ? MindsLook.orange : MindsLook.aqua, tick: tick, dark: true) } }
            VStack(spacing: 6) {
                Text("DRUM").font(Look.head(9)).foregroundColor(MindsLook.red).frame(maxWidth: .infinity, alignment: .leading)
                Key(title: "▶\u{FE0E} " + st.rowName(id: "minds", r: Int32(selected)), color: MindsLook.orange, on: true, wide: true) { hitDrum("minds", selected) }
                Key(title: "Sound design…", color: Look.purple, wide: true) { design = true }
                Spacer(minLength: 0)
            }
            .padding(6).plate(Look.faceD)
        }
    }
}

/// One Minds drum's sound (tune, decay, tone, level, punch, snap, noise, drive, cutoff, pan), or the whole
/// kit's (amp envelope, filter, bitcrush). "Drum ▾" switches to another without closing.
struct MindsSoundDesign: View {
    let start: Int
    let done: (Int) -> Void
    private let st = IosStudio.shared
    @State private var tab = -1
    var body: some View {
        let t = tab < 0 ? start : tab
        let name = t < 8 ? st.rowName(id: "minds", r: Int32(t)) : "Whole kit"
        ZStack {
            Look.night.ignoresSafeArea()
            VStack(alignment: .leading, spacing: 6) {
                HStack {
                    Text("MINDS · SOUND DESIGN").font(Look.head(12)).foregroundColor(.white)
                    Spacer()
                    Key(title: "Hit it", color: Look.yellow) { if t < 8 { hitDrum("minds", t) } }
                    Key(title: "DONE", color: Look.green, on: true) { done(t) }
                }
                Menu {
                    ForEach(0..<8, id: \.self) { i in Button(st.rowName(id: "minds", r: Int32(i))) { tab = i; hitDrum("minds", i) } }
                    Button("Whole kit (envelope, filter, crush)") { tab = 8 }
                } label: { menuKey("Drum ▾  " + name, Look.yellow) }
                ScrollView {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 68), spacing: 4)], spacing: 8) {
                        ForEach(Array(st.mindsDrumParams(d: Int32(t)).enumerated()), id: \.element) { k, pid in ParamKnob(block: "minds", pid: pid, color: Look.accent(k)) }
                    }
                    .padding(10).plate()
                }
            }
            .padding(12)
        }
        .onAppear { if start < 8 { hitDrum("minds", start) } }
    }
}
