import SwiftUI
import Shared

/// Every setting of a block's sound, section by section: sliders (and choices), the same params as
/// the Android sound drawer. Hollows adds its kits, its eight instruments and "make it a…".
struct SoundDrawer: View {
    let block: String
    var title: String? = nil
    let done: () -> Void
    private let st = IosStudio.shared
    @State private var section = 0
    @State private var slot = 0
    @State private var tick = 0   // redraws after a kit or recipe changes many values

    var body: some View {
        // Hollows: only the chosen instrument's groups (Strike, Body, Ring, Tone A, Tone B, Mix, Heard) and the kit's own
        let sections = st.sections(id: block).filter { block != "hollows" || !$0.hasPrefix("Instrument ") || $0.hasPrefix("Instrument \(slot + 1) ·") }
        ZStack {
            Look.night.ignoresSafeArea()
            VStack(alignment: .leading, spacing: 6) {
                HStack {
                    Text((title ?? IosAudio.shared.title(id: block) + " · sound").uppercased()).font(Look.head(12)).foregroundColor(.white)
                    Spacer()
                    Key(title: "DONE", color: Look.green, on: true) { done() }
                }
                if block == "hollows" { hollowsBar }
                if !IosStudio.shared.blockTypes().filter({ $0 == block }).isEmpty && !StudioModel.shared.s.presetNames(blockId: block).isEmpty { presetsBar }
                if block == "minds" || block == "hollows" {
                    // a drop-down of what to work on, instead of scrolling along tabs to find it
                    Menu {
                        ForEach(Array(sections.enumerated()), id: \.offset) { i, s in Button(s) { section = i } }
                    } label: {
                        Text((sections.indices.contains(section) ? sections[section] : "Choose") + "  ▾").font(Look.body(15)).foregroundColor(Look.ink)
                            .padding(.horizontal, 12).frame(minHeight: 38).plate()
                    }
                } else { ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 4) {
                        ForEach(Array(sections.enumerated()), id: \.offset) { i, s in
                            Key(title: s, color: Look.accent(i), on: i == section) {
                                section = i
                                // Hollows: an instrument's tab picks that instrument
                                if block == "hollows", s.hasPrefix("Instrument "), let n = Int(s.dropFirst(11).prefix(while: { $0.isNumber })) { slot = n - 1; st.hollowsChosen = Int32(slot) }
                            }
                        }
                    }
                } }
                ScrollView {
                    let ids: [String] = sections.indices.contains(section) ? st.params(id: block, section: sections[section]) : []
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 230), spacing: 8)], spacing: 8) {
                        ForEach(ids, id: \.self) { pid in ParamRow(block: block, pid: pid, tick: tick) }
                    }
                    if block == "hollows" { Text("Instrument \(slot + 1) — Character: " + st.hollowsCharacter(slot: Int32(slot)) + "\nEvery hit lands on what's still ringing: play a ride fast and the wash builds up, changing the next hit. Hold a step in the grid for the second hit (" + st.hollowsAltName(slot: Int32(slot)) + ").").font(Look.body(13)).foregroundColor(Look.hi).padding(.top, 6) }
                }
            }
            .padding(12)
        }
    }

    /// The block's factory sounds (the same as on Android).
    private var presetsBar: some View {
        Menu {
            ForEach(Array(StudioModel.shared.s.presetNames(blockId: block).enumerated()), id: \.offset) { i, n in Button(n) { StudioModel.shared.s.applyPreset(blockId: block, i: Int32(i)); tick += 1 } }
        } label: { Text("PRESETS…").font(Look.body(15)).foregroundColor(Look.ink).padding(.horizontal, 12).frame(minHeight: 38).plate() }
    }

    private var hollowsBar: some View {
        HStack(spacing: 4) {
            Menu {
                ForEach(Array(st.hollowsKits().enumerated()), id: \.offset) { k, n in Button(n) { st.hollowsApplyKit(k: Int32(k)); tick += 1 } }
            } label: { Text("KITS…").font(Look.body(15)).foregroundColor(Look.ink).padding(.horizontal, 12).frame(minHeight: 38).plate() }
            // which instrument to work on: a drop-down
            Menu {
                ForEach(0..<8, id: \.self) { i in Button("\(i + 1). " + st.rowName(id: "hollows", r: Int32(i))) { slot = i; st.hollowsChosen = Int32(i); section = 0; tick += 1 } }
            } label: { Text("\(slot + 1). " + st.rowName(id: "hollows", r: Int32(slot)) + " ▾").font(Look.body(15)).foregroundColor(Look.ink).lineLimit(1).padding(.horizontal, 12).frame(minHeight: 38).plate() }
            Menu {
                ForEach(0..<8, id: \.self) { i in
                    if i != slot { Button("Onto \(i + 1). " + st.rowName(id: "hollows", r: Int32(i))) { st.hollowsCopy(from: Int32(slot), to: Int32(i)); slot = i; st.hollowsChosen = Int32(i); tick += 1 } }
                }
            } label: { Text("COPY TO…").font(Look.body(15)).foregroundColor(Look.ink).padding(.horizontal, 12).frame(minHeight: 38).plate() }
            Menu {
                ForEach(Array(st.hollowsRecipes().enumerated()), id: \.offset) { r, n in Button(n) { st.hollowsApplyRecipe(slot: Int32(slot), r: Int32(r)); tick += 1 } }
            } label: { Text("MAKE IT A…").font(Look.body(15)).foregroundColor(Look.ink).padding(.horizontal, 12).frame(minHeight: 38).plate() }
        }
    }
}

/// One setting: its name, value and a slider (or ◀ choice ▶). Double-tap puts it back as it started.
struct ParamRow: View {
    let block: String
    let pid: String
    let tick: Int
    private let st = IosStudio.shared
    @State private var v: Float = 0
    @State private var shown = ""

    var body: some View {
        let choices = st.paramChoices(id: block, pid: pid)
        VStack(alignment: .leading, spacing: 2) {
            HStack {
                Text(st.paramName(id: block, pid: pid)).font(Look.body(14)).foregroundColor(Look.ink).lineLimit(1)
                Spacer()
                Text(shown).font(Look.body(14)).foregroundColor(Look.deep)
            }
            if choices.isEmpty {
                Slider(value: Binding(get: { v }, set: { n in v = n; st.setParamNorm(id: block, pid: pid, n: n); shown = st.paramText(id: block, pid: pid) }), in: 0...1)
                    .tint(Look.purple)
            } else {
                Stepper5(label: "", value: shown) { d in
                    let i = (Int(st.paramIndex(id: block, pid: pid)) + d + choices.count) % choices.count
                    st.setParamIndex(id: block, pid: pid, i: Int32(i)); shown = st.paramText(id: block, pid: pid)
                }
            }
        }
        .padding(10).plate()
        .onTapGesture(count: 2) { st.resetParam(id: block, pid: pid); refresh() }
        .onAppear { refresh() }
        .onChange(of: tick) { _ in refresh() }
    }
    private func refresh() { v = st.paramNorm(id: block, pid: pid); shown = st.paramText(id: block, pid: pid) }
}

/// The drum grid (Minds, Hollows): a row per drum, 16, 32, 48 or 64 steps shown a bar (16) at a time. Minds: tap on/off. Hollows: tap for
/// soft, medium, loud, off; drag a step up or down for its exact velocity; hold a step for the instrument's second hit (a dot marks it). The playhead shows while playing.
struct DrumGrid: View {
    let block: String
    private let st = IosStudio.shared
    @State private var tick = 0
    @State private var downAt: Date?
    @State private var dragV: Float = -1   // while dragging a step up/down: its velocity when the drag started
    @State private var page = 0
    @State private var follow = true
    private var hollows: Bool { block == "hollows" }
    // Hollows is black, white and yellow
    static let hYel = Color(red: 0.95, green: 0.82, blue: 0.18), hWhite = Color(red: 0.91, green: 0.91, blue: 0.89)
    private func rowColor(_ r: Int) -> Color { hollows ? (r % 2 == 0 ? DrumGrid.hYel.opacity(1 - Double(r / 2) * 0.12) : DrumGrid.hWhite.opacity(1 - Double(r / 2) * 0.12)) : Look.accent(r) }
    private var len: Int { Int(st.loopLength(id: block)) }
    private var pages: Int { max(1, (len + 15) / 16) }
    /** The first step on screen: follows the playhead while playing unless you turned to a bar yourself. */
    private func first() -> Int {
        var p = page
        let play = Int(st.playStep(id: block))
        if follow && play >= 0 { p = play / 16 }
        return min(max(p, 0), pages - 1) * 16
    }
    var body: some View {
        VStack(spacing: 4) {
            HStack(spacing: 4) {
                Stepper5(label: "Steps", value: "\(len)") { d in st.setLoopLength(id: block, n: Int32(min(64, max(16, len + d * 16)))); tick += 1 }.frame(width: 110)
                Stepper5(label: "Bar", value: "\(first() / 16 + 1)/\(pages)" + (follow ? " ▸" : "")) { d in follow = false; page = ((first() / 16 + d) % pages + pages) % pages; tick += 1 }
                    .frame(width: 104).onTapGesture(count: 2) { follow = true; tick += 1 }
                Key(title: st.seqOn(id: block) ? "SEQ ON" : "SEQ OFF", color: hollows ? DrumGrid.hYel : Look.green, on: st.seqOn(id: block)) { st.setSeqOn(id: block, on: !st.seqOn(id: block)); tick += 1 }
                if block == "minds" {
                    Key(title: "NEW LAYER", color: Look.purple) { st.mindsNewLayer(); tick += 1 }
                    Key(title: "KEEP", color: Look.purple) { st.mindsKeep(); tick += 1 }
                }
                Key(title: "CLEAR", color: Look.red) { st.clearGrid(id: block); tick += 1 }
                Spacer()
            }
            GeometryReader { geo in
                TimelineView(.animation(minimumInterval: 1.0 / 30)) { _ in
                    Canvas { ctx, size in
                        let rows = Int(st.rows(id: block)), label: CGFloat = 76
                        let rh = size.height / CGFloat(rows), cw = (size.width - label) / 16
                        let play = Int(st.playStep(id: block))
                        let f0 = first(), n = len
                        let band = hollows ? DrumGrid.hYel : Look.accent(0)
                        ctx.fill(Path(CGRect(origin: .zero, size: size)), with: .color(hollows ? .black : Look.ink))
                        for r in 0..<rows {
                            let y = CGFloat(r) * rh
                            ctx.fill(Path(CGRect(x: 2, y: y + 2, width: label - 4, height: rh - 4)), with: .color(rowColor(r).opacity(0.85)))
                            ctx.draw(Text(st.rowName(id: block, r: Int32(r))).font(Look.body(12)).foregroundColor(hollows ? .black : .white), at: CGPoint(x: label / 2, y: y + rh / 2))
                            for col in 0..<16 {
                                let s = f0 + col
                                let x = label + CGFloat(col) * cw
                                let cell = CGRect(x: x + 2, y: y + 2, width: cw - 4, height: rh - 4)
                                ctx.fill(Path(cell), with: .color(hollows ? (col / 4 % 2 == 0 ? Color(white: 0.11) : Color(white: 0.16)) : (col / 4 % 2 == 0 ? Look.deep : Look.shade)))
                                // the first step of every bar wears a band of the block's colour
                                if s % 16 == 0 { ctx.fill(Path(cell), with: .color(band.opacity(0.22))); ctx.fill(Path(CGRect(x: cell.minX, y: cell.minY, width: cell.width, height: 2)), with: .color(band)) }
                                let v = CGFloat(st.step(id: block, r: Int32(r), s: Int32(s)))
                                if v > 0 {
                                    let hh = (rh - 4) * (0.35 + 0.65 * v)
                                    ctx.fill(Path(CGRect(x: cell.minX, y: cell.maxY - hh, width: cell.width, height: hh)), with: .color(rowColor(r).opacity(0.5 + 0.5 * Double(v))))
                                } else if block == "minds" && st.mindsGenerated(r: Int32(r), s: Int32(s)) {
                                    ctx.fill(Path(ellipseIn: CGRect(x: cell.midX - 3, y: cell.midY - 3, width: 6, height: 6)), with: .color(Look.hi.opacity(0.6)))
                                }
                                if st.stepAlt(id: block, r: Int32(r), s: Int32(s)) && v > 0 {
                                    ctx.fill(Path(CGRect(x: cell.minX + 2, y: cell.minY + 2, width: 6, height: 6)), with: .color(hollows ? .black : .white))
                                }
                                if s == play { ctx.fill(Path(CGRect(x: cell.minX, y: cell.minY, width: cell.width, height: 3)), with: .color(hollows ? DrumGrid.hWhite : Look.yellow)) }
                                if s >= n { ctx.fill(Path(cell), with: .color(Color.black.opacity(0.7))) }
                            }
                        }
                        _ = tick
                    }
                }
                .gesture(DragGesture(minimumDistance: 0).onChanged { v in
                    if downAt == nil { downAt = Date() }
                    // Hollows: drag a step up or down for its exact velocity
                    guard block == "hollows" else { return }
                    let rows = Int(st.rows(id: block)), label: CGFloat = 76
                    let p = v.startLocation
                    let r = Int(p.y / (geo.size.height / CGFloat(rows))), col = Int((p.x - label) / ((geo.size.width - label) / 16)), s = first() + col
                    guard p.x >= label, r >= 0, r < rows, col >= 0, col < 16, s < len else { return }
                    if dragV < 0 && abs(v.translation.height) > 10 { let cur = st.step(id: block, r: Int32(r), s: Int32(s)); dragV = cur > 0 ? cur : 0.5 }
                    if dragV >= 0 { st.setStepVel(id: block, r: Int32(r), s: Int32(s), v: max(0.05, min(1, dragV + Float(-v.translation.height / 140)))); tick += 1 }
                }.onEnded { v in
                    let held = Date().timeIntervalSince(downAt ?? Date()) > 0.45; downAt = nil
                    if dragV >= 0 { dragV = -1; return }
                    let rows = Int(st.rows(id: block)), label: CGFloat = 76
                    let p = v.location
                    let r = Int(p.y / (geo.size.height / CGFloat(rows)))
                    guard r >= 0 && r < rows else { return }
                    if p.x < label { IosAudio.shared.noteOn(id: block, key: Int32(0x1400_0000 + r), note: Int32(36 + r), vel: 0.85); IosAudio.shared.noteOff(id: block, key: Int32(0x1400_0000 + r)); return }
                    let col = Int((p.x - label) / ((geo.size.width - label) / 16)), s = first() + col
                    guard col >= 0 && col < 16 && s < len else { return }
                    if held && block == "hollows" { st.holdStep(id: block, r: Int32(r), s: Int32(s)) } else { st.tapStep(id: block, r: Int32(r), s: Int32(s)) }
                    tick += 1
                })
            }
        }
    }
}

/// A melodic block's step sequencer: 16, 32, 48 or 64 steps (a bar of 16 on screen), a row per note of the scale (the root at the bottom).
/// Tap a step at a note to play that note there; tap it again to take it away. ACCENT, then a step, makes it louder.
struct NoteGrid: View {
    let block: String
    private let st = IosStudio.shared
    @State private var tick = 0
    @State private var accenting = false
    @State private var chordSlot = 0
    @State private var page = 0
    @State private var follow = true
    private var len: Int { Int(st.noteSteps(id: block)) }
    private var pages: Int { max(1, (len + 15) / 16) }
    private func first() -> Int {
        var p = page
        let play = Int(st.notePlayStep(id: block))
        if follow && play >= 0 { p = play / 16 }
        return min(max(p, 0), pages - 1) * 16
    }
    var body: some View {
        VStack(spacing: 4) {
            HStack(spacing: 4) {
                Stepper5(label: "Steps", value: "\(len)") { d in st.setNoteSteps(id: block, n: Int32(min(64, max(16, len + d * 16)))); tick += 1 }.frame(width: 100)
                Stepper5(label: "Bar", value: "\(first() / 16 + 1)/\(pages)" + (follow ? " ▸" : "")) { d in follow = false; page = ((first() / 16 + d) % pages + pages) % pages; tick += 1 }
                    .frame(width: 100).onTapGesture(count: 2) { follow = true; tick += 1 }
                Key(title: st.seqOn(id: block) ? "SEQ ON" : "SEQ OFF", color: Look.green, on: st.seqOn(id: block)) { st.setSeqOn(id: block, on: !st.seqOn(id: block)); tick += 1 }
                Key(title: "ACCENT", color: Look.yellow, on: accenting) { accenting.toggle() }
                Key(title: "CLEAR", color: Look.red) { st.clearNotes(id: block); tick += 1 }
                Spacer()
                // the chord the line is built on (the chord buttons step aside in sequence mode)
                Stepper5(label: "Chord", value: StudioModel.shared.s.chordName(d: Int32(chordSlot))) { d in
                    chordSlot = (chordSlot + d + 7) % 7
                    if st.seqOn(id: block) { StudioModel.shared.s.chordOn(degree: Int32(chordSlot), keyBase: 0x1000_0000, vel: 0.8) }
                    tick += 1
                }.frame(width: 110)
            }
            GeometryReader { geo in
                TimelineView(.animation(minimumInterval: 1.0 / 30)) { _ in
                    Canvas { ctx, size in
                        let rows = 8, steps = len, f0 = first()
                        let rh = size.height / CGFloat(rows), cw = size.width / 16
                        let play = Int(st.notePlayStep(id: block))
                        ctx.fill(Path(CGRect(origin: .zero, size: size)), with: .color(Look.ink))
                        for col in 0..<16 {
                            let s = f0 + col
                            let x = CGFloat(col) * cw
                            let d = Int(st.noteStep(id: block, s: Int32(s)))
                            for r in 0..<rows {
                                let y = size.height - CGFloat(r + 1) * rh
                                let cell = CGRect(x: x + 2, y: y + 2, width: cw - 4, height: rh - 4)
                                ctx.fill(Path(cell), with: .color(s >= steps ? Look.ink.opacity(0.6) : (col / 4 % 2 == 0 ? Look.deep : Look.shade)))
                                if s % 16 == 0 && s < steps { ctx.fill(Path(cell), with: .color(Look.accent(1).opacity(0.3))) }
                                if d == r { ctx.fill(Path(cell), with: .color(st.noteAccent(id: block, s: Int32(s)) ? Look.yellow : Look.accent(r))) }
                            }
                            if s == play { ctx.fill(Path(CGRect(x: x + 2, y: 0, width: cw - 4, height: 3)), with: .color(Look.yellow)) }
                            if s % 16 == 0 && s < steps { ctx.fill(Path(CGRect(x: x + 2, y: size.height - 3, width: cw - 4, height: 3)), with: .color(Look.accent(1))) }
                        }
                        _ = tick
                    }
                }
                .gesture(DragGesture(minimumDistance: 0).onEnded { v in
                    let col = Int(v.location.x / (geo.size.width / 16)), r = 7 - Int(v.location.y / (geo.size.height / 8)), s = first() + col
                    guard col >= 0 && col < 16 && r >= 0 && r < 8 && s < len else { return }
                    if accenting { st.toggleAccent(id: block, s: Int32(s)) } else { st.tapNote(id: block, s: Int32(s), d: Int32(r)) }
                    tick += 1
                })
            }
        }
    }
}

/// Adding a block to the session.
struct BlockPicker: View {
    let have: [String]
    let pick: (String) -> Void
    let cancel: () -> Void
    private let st = IosStudio.shared
    var body: some View {
        ZStack {
            Look.night.ignoresSafeArea()
            VStack(alignment: .leading, spacing: 8) {
                HStack { Text("ADD A BLOCK").font(Look.head(12)).foregroundColor(.white); Spacer(); Key(title: "CANCEL", color: Look.red) { cancel() } }
                ScrollView {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 240), spacing: 8)], spacing: 8) {
                        ForEach(st.blockTypes().filter { !have.contains($0) }, id: \.self) { id in
                            VStack(alignment: .leading, spacing: 4) {
                                Text(IosAudio.shared.title(id: id)).font(Look.head(11)).foregroundColor(Look.ink)
                                Text(st.blockBlurb(id: id)).font(Look.body(14)).foregroundColor(Look.deep)
                            }
                            .frame(maxWidth: .infinity, minHeight: 60, alignment: .leading).padding(10).plate()
                            .onTapGesture { pick(id) }
                        }
                    }
                }
            }
            .padding(16)
        }
    }
}
