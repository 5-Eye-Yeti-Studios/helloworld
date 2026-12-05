import SwiftUI
import Shared

/// Every setting of a block's sound, section by section: sliders (and choices), the same params as
/// the Android sound drawer. The drum blocks show only the whole kit's settings and the effects here
/// (each drum or instrument has its own Sound design window on its page); the XY pad's axes are chosen
/// by tapping their names on the pad.
struct SoundDrawer: View {
    let block: String
    var title: String? = nil
    let done: () -> Void
    private let st = IosStudio.shared
    @State private var section = 0
    @State private var tick = 0   // redraws after a preset changes many values

    var body: some View {
        let sections = st.drawerSections(id: block)
        ZStack {
            Tv.wood.ignoresSafeArea()
            VStack(alignment: .leading, spacing: 6) {
                HStack {
                    Text((title ?? IosAudio.shared.title(id: block) + " · sound").uppercased()).font(Look.head(12)).foregroundColor(Pal.cream)
                    Spacer()
                    if !IosStudio.shared.blockTypes().filter({ $0 == block }).isEmpty && !StudioModel.shared.s.presetNames(blockId: block).isEmpty { presetsBar }
                    Key(title: "Done", color: Pal.aqua, on: true) { done() }
                }
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 4) {
                        ForEach(Array(sections.enumerated()), id: \.offset) { i, s in
                            Key(title: s, color: Look.accent(i), on: i == section) { section = i }
                        }
                    }
                }
                ScrollView {
                    let ids: [String] = sections.indices.contains(section) ? st.params(id: block, section: sections[section]) : []
                    // as on Android: the section on a grey plate with a coloured title bar, a knob per setting
                    // (drag up or down; tap a choice to step through it; double-tap to put it back)
                    VStack(alignment: .leading, spacing: 6) {
                        HStack(spacing: 6) {
                            Rectangle().fill(Look.accent(section)).frame(width: 10, height: 10).overlay(Rectangle().stroke(Look.ink, lineWidth: 1.5))
                            Text(sections.indices.contains(section) ? sections[section] : "").font(Look.head(11)).foregroundColor(Look.ink)
                        }
                        Rectangle().fill(Look.accent(section)).frame(height: 3)
                        LazyVGrid(columns: [GridItem(.adaptive(minimum: 74), spacing: 6)], spacing: 10) {
                            ForEach(ids, id: \.self) { pid in ParamKnob(block: block, pid: pid, color: Look.accent(section), tick: tick) }
                        }
                    }
                    .padding(12).plate()
                }
            }
            .padding(12)
        }
    }

    /// The block's factory sounds (the same as on Android).
    private var presetsBar: some View {
        Menu {
            ForEach(Array(StudioModel.shared.s.presetNames(blockId: block).enumerated()), id: \.offset) { i, n in Button(n) { StudioModel.shared.s.applyPreset(blockId: block, i: Int32(i)); tick += 1 } }
        } label: { Text("Presets ▾").font(Look.body(15)).foregroundColor(Pal.brownD).padding(.horizontal, 12).frame(minHeight: 38).pixelBox(Pal.cream) }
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

/// The drum grid (Minds, Hollows): a row per drum, 16, 32, 48 or 64 steps shown a bar (16) at a time. Tap a
/// drum's name to choose it (and hear it). Minds: tap a step on/off. Hollows: tap for soft, medium, loud,
/// off; drag a step up or down for its exact velocity; hold a step for the instrument's second hit (a
/// dot marks it). The playhead shows while playing.
struct DrumGrid: View {
    let block: String
    @ObservedObject var paging: StepPaging
    @Binding var selected: Int
    private let st = IosStudio.shared
    @State private var tick = 0
    @State private var downAt: Date?
    @State private var dragV: Float = -1   // while dragging a step up/down: its velocity when the drag started
    private var hollows: Bool { block == "hollows" }
    private func rowColor(_ r: Int) -> Color { hollows ? HollowsLook.rows[r % 8] : MindsLook.rows[r % 8] }
    private var len: Int { Int(st.loopLength(id: block)) }
    private func first() -> Int { paging.first(len: len, play: Int(st.playStep(id: block))) }
    var body: some View {
        GeometryReader { geo in
            TimelineView(.animation(minimumInterval: 1.0 / 30)) { _ in
                Canvas { ctx, size in
                    let rows = Int(st.rows(id: block)), label: CGFloat = 76
                    let rh = size.height / CGFloat(rows), cw = (size.width - label) / 16
                    let play = Int(st.playStep(id: block))
                    let f0 = first(), n = len
                    let band = hollows ? HollowsLook.yel : MindsLook.orange
                    ctx.fill(Path(CGRect(origin: .zero, size: size)), with: .color(hollows ? .black : MindsLook.clothD))
                    for r in 0..<rows {
                        let y = CGFloat(r) * rh
                        let sel = r == selected
                        ctx.fill(Path(CGRect(x: 2, y: y + 2, width: label - 4, height: rh - 4)), with: .color(sel ? (hollows ? HollowsLook.yel : MindsLook.orange) : rowColor(r).opacity(0.85)))
                        if sel { ctx.stroke(Path(CGRect(x: 2, y: y + 2, width: label - 4, height: rh - 4)), with: .color(hollows ? .white : MindsLook.cream), lineWidth: 2) }
                        ctx.draw(Text(st.rowName(id: block, r: Int32(r))).font(Look.body(st.rowName(id: block, r: Int32(r)).count > 10 ? 10 : 12)).foregroundColor(hollows ? .black : (sel ? MindsLook.cream : MindsLook.brownD)), at: CGPoint(x: label / 2, y: y + rh / 2))
                        for col in 0..<16 {
                            let s = f0 + col
                            let x = label + CGFloat(col) * cw
                            let cell = CGRect(x: x + 2, y: y + 2, width: cw - 4, height: rh - 4)
                            ctx.fill(Path(cell), with: .color(hollows ? (col / 4 % 2 == 0 ? HollowsLook.cell : HollowsLook.cellL) : (col / 4 % 2 == 0 ? MindsLook.wood : MindsLook.woodL)))
                            // the first step of every bar wears a band of the block's colour
                            if s % 16 == 0 { ctx.fill(Path(cell), with: .color(band.opacity(0.22))); ctx.fill(Path(CGRect(x: cell.minX, y: cell.minY, width: cell.width, height: 2)), with: .color(band)) }
                            let v = CGFloat(st.step(id: block, r: Int32(r), s: Int32(s)))
                            if v > 0 {
                                let hh = (rh - 4) * (0.35 + 0.65 * v)
                                ctx.fill(Path(CGRect(x: cell.minX, y: cell.maxY - hh, width: cell.width, height: hh)), with: .color(rowColor(r).opacity(0.5 + 0.5 * Double(v))))
                            } else if block == "minds" && st.mindsGenerated(r: Int32(r), s: Int32(s)) {
                                ctx.fill(Path(ellipseIn: CGRect(x: cell.midX - 3, y: cell.midY - 3, width: 6, height: 6)), with: .color(MindsLook.cream.opacity(0.6)))
                            }
                            if st.stepAlt(id: block, r: Int32(r), s: Int32(s)) && v > 0 {
                                ctx.fill(Path(CGRect(x: cell.minX + 2, y: cell.minY + 2, width: 6, height: 6)), with: .color(hollows ? .black : .white))
                            }
                            if s == play { ctx.fill(Path(CGRect(x: cell.minX, y: cell.minY, width: cell.width, height: 3)), with: .color(hollows ? HollowsLook.white : MindsLook.cream)) }
                            if s >= n { ctx.fill(Path(cell), with: .color(Color.black.opacity(0.7))) }
                        }
                    }
                    if !st.seqOn(id: block) { ctx.fill(Path(CGRect(x: label, y: 0, width: size.width - label, height: size.height)), with: .color(Color.black.opacity(0.5))) }
                    _ = tick; _ = selected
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
                if dragV >= 0 { dragV = -1; StudioModel.shared.s.save(); return }
                let rows = Int(st.rows(id: block)), label: CGFloat = 76
                let p = v.location
                let r = Int(p.y / (geo.size.height / CGFloat(rows)))
                guard r >= 0 && r < rows else { return }
                if p.x < label { selected = r; hitDrum(block, r); return }
                let col = Int((p.x - label) / ((geo.size.width - label) / 16)), s = first() + col
                guard col >= 0 && col < 16 else { return }
                if s >= len { StudioModel.shared.say("Past the end of the loop: lengthen it with Steps"); return }
                if held && block == "hollows" { st.holdStep(id: block, r: Int32(r), s: Int32(s)) } else { st.tapStep(id: block, r: Int32(r), s: Int32(s)) }
                StudioModel.shared.s.save()
                tick += 1
            })
        }
    }
}

/// A melodic block's step sequencer (16, 32, 48 or 64 steps of 16th notes, a bar of 16 on screen): a row per
/// note of the scale (from the chord it's built on, the root at the bottom), then accents and slides. Along
/// the top: the page's Seq / Latch / Strum keys, the chord it's built on, Steps, Bar, Octave, Gate, Clear.
struct SeqPanel<Lead: View>: View {
    let block: String
    @ViewBuilder let lead: () -> Lead
    private let st = IosStudio.shared
    @StateObject private var paging = StepPaging()
    @State private var tick = 0
    @State private var chordSlot = 0
    private var len: Int { Int(st.noteSteps(id: block)) }
    private func first() -> Int { paging.first(len: len, play: Int(st.notePlayStep(id: block))) }
    var body: some View {
        VStack(spacing: 4) {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 4) {
                    lead()
                    Stepper5(label: "Chord", value: StudioModel.shared.s.chordName(d: Int32(chordSlot))) { d in
                        chordSlot = ((chordSlot + d) % 7 + 7) % 7
                        st.setSeqChord(id: block, slot: Int32(chordSlot)); StudioModel.shared.s.save(); tick += 1
                    }.frame(width: 104)
                    PagingBar(paging: paging, len: { Int(st.noteSteps(id: block)) }, play: { Int(st.notePlayStep(id: block)) },
                              setLen: { n in st.setNoteSteps(id: block, n: Int32(n)); StudioModel.shared.s.save(); tick += 1 }).frame(width: 190)
                    Stepper5(label: "Octave", value: "\(st.seqOctave(id: block))") { d in st.shiftSeqOctave(id: block, d: Int32(d)); StudioModel.shared.s.save(); tick += 1 }.frame(width: 90)
                    Stepper5(label: "Gate", value: st.seqGate(id: block)) { d in st.shiftSeqGate(id: block, d: Int32(d)); StudioModel.shared.s.save(); tick += 1 }.frame(width: 90)
                    Key(title: "Clear") { st.clearNotes(id: block); StudioModel.shared.s.save(); tick += 1 }
                }
            }
            GeometryReader { geo in
                TimelineView(.animation(minimumInterval: 1.0 / 30)) { _ in
                    Canvas { ctx, size in
                        let rows = 10, steps = len, f0 = first(), lab: CGFloat = 44
                        let rh = size.height / CGFloat(rows), cw = (size.width - lab) / 16
                        let play = Int(st.notePlayStep(id: block))
                        let accent = Look.accent(1)
                        ctx.fill(Path(CGRect(origin: .zero, size: size)), with: .color(Look.hi))
                        for r in 0..<rows {
                            let y = CGFloat(r) * rh
                            let name = r < 8 ? st.seqRowName(id: block, degree: Int32(7 - r)) : (r == 8 ? "Acc" : "Slide")
                            ctx.draw(Text(name).font(Look.body(11)).foregroundColor(Look.ink), at: CGPoint(x: 6, y: y + rh / 2), anchor: .leading)
                            for col in 0..<16 {
                                let s = f0 + col
                                let x = lab + CGFloat(col) * cw
                                let cell = CGRect(x: x + 1, y: y + 1, width: cw - 2, height: rh - 2)
                                let d = Int(st.noteStep(id: block, s: Int32(s)))
                                let lit = r < 8 ? d == 7 - r : (r == 8 ? st.noteAccent(id: block, s: Int32(s)) : st.noteSlide(id: block, s: Int32(s)))
                                let cur = play == s
                                let bc: Color = lit && cur ? Look.yellow : lit ? (r < 8 ? Look.accent(7 - r) : (r == 8 ? Look.red : Look.green))
                                    : s >= steps ? Look.face.opacity(0.4) : cur ? Look.yellow.opacity(0.5) : s % 4 == 0 ? Look.face : Look.face.opacity(0.7)
                                ctx.fill(Path(cell), with: .color(bc))
                                // the first step of every bar wears a band of the block's colour
                                if s % 16 == 0 && s < steps && !lit { ctx.fill(Path(cell), with: .color(accent.opacity(0.22))); ctx.fill(Path(CGRect(x: cell.minX, y: cell.minY, width: cell.width, height: 2)), with: .color(accent)) }
                            }
                        }
                        _ = tick
                    }
                }
                .gesture(DragGesture(minimumDistance: 0).onEnded { v in
                    let lab: CGFloat = 44
                    guard v.location.x >= lab else { return }
                    let col = Int((v.location.x - lab) / ((geo.size.width - lab) / 16)), r = Int(v.location.y / (geo.size.height / 10)), s = first() + col
                    guard col >= 0 && col < 16 && r >= 0 && r < 10 else { return }
                    if s >= len { StudioModel.shared.say("Past the end of the loop: lengthen it with Steps"); return }
                    if r < 8 { st.tapNote(id: block, s: Int32(s), d: Int32(7 - r)) } else if r == 8 { st.toggleAccent(id: block, s: Int32(s)) } else { st.toggleSlide(id: block, s: Int32(s)) }
                    StudioModel.shared.s.save()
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
            Tv.wood.ignoresSafeArea()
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
