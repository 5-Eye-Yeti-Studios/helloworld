import SwiftUI
import Shared

/// Which Pickup pad is chosen (the last one hit): its knobs and its pattern show beside the pads.
final class PickupSel: ObservableObject {
    static let shared = PickupSel()
    @Published var pad = 0
}

/// Pickup's column beside the pads, as on Android: the pad sequencer's switch and Latch; Sound, Pattern
/// and Clean/Vintage; then the chosen pad's sound (Load, ● Rec, Chop, Banks and its knobs) or its
/// pattern (a bar of 16 steps at a time: tap off → hit → accent → off, Clear pad, and Swing).
struct PickupSide: View {
    let load: (Int) -> Void
    @ObservedObject private var sel = PickupSel.shared
    @ObservedObject private var m = StudioModel.shared
    @StateObject private var paging = StepPaging()
    @State private var pattern = false
    @State private var banks = false
    private let st = IosStudio.shared
    private var s: Session { m.s }

    private func on(_ pid: String) -> Bool { st.paramIndex(id: "pickup", pid: pid) == 1 }
    private func flip(_ pid: String) { st.setParamIndex(id: "pickup", pid: pid, i: on(pid) ? 0 : 1); s.save(); m.refresh() }

    var body: some View {
        let _ = m.tick
        let pad = sel.pad
        VStack(spacing: 4) {
            HStack(spacing: 4) {
                Key(title: on("padSeq") ? "Sequencer ON" : "Sequencer OFF", color: Pal.orange, on: on("padSeq"), wide: true) {
                    flip("padSeq"); if !on("padSeq") { IosAudio.shared.allOff(id: "pickup") }
                }
                Key(title: "Latch", color: Pal.sun, on: on("padLatch"), minWidth: 70) { flip("padLatch") }
            }
            HStack(spacing: 4) {
                Key(title: "Sound", color: Pal.rose, on: !pattern, wide: true) { pattern = false }
                Key(title: "Pattern", color: Pal.rose, on: pattern, wide: true) { pattern = true }
                Key(title: on("quality") ? "Vintage" : "Clean", color: Pal.aqua, on: on("quality"), wide: true) { flip("quality") }
            }
            Text("Pad \(pad + 1) · " + s.padName(i: Int32(pad)))
                .font(Look.body(13)).foregroundColor(Pal.brownD).lineLimit(1).minimumScaleFactor(0.6)
                .frame(maxWidth: .infinity, minHeight: 26).pixelBox(Pal.cream)
            if pattern { patternPanel(pad) } else { soundPanel(pad) }
        }
        .sheet(isPresented: $banks) { BanksSheet() }
    }

    private func soundPanel(_ pad: Int) -> some View {
        ScrollView {
            VStack(spacing: 4) {
                HStack(spacing: 4) {
                    Key(title: "Load to pad", color: Pal.aqua, wide: true) { load(pad) }
                    Key(title: MicIn.shared.recordingSample ? "■ Stop" : "● Rec", color: Pal.orangeD, on: MicIn.shared.recordingSample, wide: true) {
                        if MicIn.shared.recordingSample { MicIn.shared.stopSample() }
                        else { MicIn.shared.startSample { d in SoundFile.set(d, block: "pickup", pad: pad, name: "Mic \(pad + 1)") }; m.say("Recording into pad \(pad + 1): tap ■ Stop when you're done") }
                        m.refresh()
                    }
                }
                HStack(spacing: 4) {
                    Menu {
                        Button("Equal slices") { s.chopPad(pad: Int32(pad), how: "equal") }
                        Button("At each hit") { s.chopPad(pad: Int32(pad), how: "hits") }
                        Button("By the beat") { s.chopPad(pad: Int32(pad), how: "beat") }
                        Button("By half beats") { s.chopPad(pad: Int32(pad), how: "half") }
                        Button("By the bar") { s.chopPad(pad: Int32(pad), how: "bar") }
                    } label: {
                        Text("Chop…").font(Look.body(15)).foregroundColor(Pal.brownD).frame(maxWidth: .infinity, minHeight: 38).pixelBox(Pal.cream)
                    }
                    Key(title: "Banks…", color: Pal.honey, wide: true) { banks = true }
                }
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 68), spacing: 2)], spacing: 6) {
                    ForEach(Array(st.pickupPadKnobs(pad: Int32(pad)).enumerated()), id: \.element) { k, pid in
                        ParamKnob(block: "pickup", pid: pid, color: Look.accent(k), tick: m.tick)
                    }
                }
                .padding(6).plate()
            }
        }
    }

    private func patternPanel(_ pad: Int) -> some View {
        VStack(spacing: 4) {
            HStack(spacing: 4) {
                PagingBar(paging: paging, len: { Int(st.loopLength(id: "pickup")) }, play: { Int(st.pickupPlayStep()) },
                          setLen: { st.setLoopLength(id: "pickup", n: Int32($0)); s.save() })
                Key(title: "Clear pad", minWidth: 80) { st.pickupClearPad(pad: Int32(pad)); s.save(); paging.tick += 1 }
            }
            TimelineView(.periodic(from: .now, by: 0.1)) { _ in
                let len = Int(st.loopLength(id: "pickup")), play = Int(st.pickupPlayStep())
                let first = paging.first(len: len, play: play)
                let _ = paging.tick
                VStack(spacing: 3) {
                    ForEach(0..<2, id: \.self) { r in
                        HStack(spacing: 3) {
                            ForEach(0..<8, id: \.self) { c in
                                let step = first + r * 8 + c
                                let v = st.pickupStep(pad: Int32(pad), s: Int32(step))
                                let cur = play == step
                                let col: Color = step >= len ? Pal.paper.opacity(0.35) : v >= 0.95 ? Pal.orangeD : v > 0 ? Pal.rose : cur ? Pal.sun : step % 4 == 0 ? Pal.paper : Pal.cream
                                Rectangle().fill(Color.clear)
                                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                                    .pixelBox(col, border: cur ? Pal.orange : Pal.brownD)
                                    .contentShape(Rectangle())
                                    .onTapGesture {
                                        if step >= len { m.say("Past the end of the loop: lengthen it with Steps"); return }
                                        st.pickupCycleStep(pad: Int32(pad), s: Int32(step)); s.save(); paging.tick += 1
                                    }
                            }
                        }
                    }
                }
            }
            HStack { ParamKnob(block: "pickup", pid: "swing", color: Look.purple, tick: m.tick, dark: true); Spacer() }
        }
    }
}
