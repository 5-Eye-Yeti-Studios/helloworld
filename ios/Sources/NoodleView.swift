import SwiftUI
import Shared

/// Drives the shared Noodler: a look at the input every 10 ms off the main thread, the screen
/// refreshed a few times a second, and the careful listen-back when it stops.
final class Noodle: ObservableObject {
    static let shared = Noodle()
    var n: Noodler { IosSession.shared.session.noodler }
    @Published var tick = 0
    @Published var active = false
    private let q = DispatchQueue(label: "noodler", qos: .userInteractive)
    private var looker: DispatchSourceTimer?
    private var ui: Timer?
    private let d = UserDefaults.standard

    init() { load() }
    private func load() {
        let n = self.n
        if d.object(forKey: "nSnap") != nil { n.snap = d.bool(forKey: "nSnap") }
        if d.object(forKey: "nSens") != nil { n.sensitivity = d.float(forKey: "nSens") }
        if d.object(forKey: "nConf") != nil { n.confidence = d.float(forKey: "nConf") }
        if d.object(forKey: "nSettle") != nil { n.settleMs = Int32(d.integer(forKey: "nSettle")) }
        if d.object(forKey: "nStick") != nil { n.stickCents = Int32(d.integer(forKey: "nStick")) }
        if d.object(forKey: "nShort") != nil { n.shortestMs = Int32(d.integer(forKey: "nShort")) }
        if d.object(forKey: "nOct") != nil { n.octave = Int32(d.integer(forKey: "nOct")) }
        if d.object(forKey: "nQuant") != nil { n.quantize = Int32(d.integer(forKey: "nQuant")) }
    }
    func save() {
        d.set(n.snap, forKey: "nSnap"); d.set(n.sensitivity, forKey: "nSens"); d.set(n.confidence, forKey: "nConf")
        d.set(Int(n.settleMs), forKey: "nSettle"); d.set(Int(n.stickCents), forKey: "nStick"); d.set(Int(n.shortestMs), forKey: "nShort")
        d.set(Int(n.octave), forKey: "nOct"); d.set(Int(n.quantize), forKey: "nQuant")
        tick += 1
    }

    func start(_ mode: NoodlerMode) {
        MicIn.shared.ensure { ok in
            guard ok else { return }
            IosSession.shared.session.stop()
            self.n.start(m: mode)
            self.active = true
            let t = DispatchSource.makeTimerSource(queue: self.q)
            t.schedule(deadline: .now() + 0.05, repeating: .milliseconds(10))
            t.setEventHandler { [weak self] in self?.n.look() }
            t.resume(); self.looker = t
            self.ui?.invalidate()
            self.ui = Timer.scheduledTimer(withTimeInterval: 0.06, repeats: true) { [weak self] _ in self?.tick += 1 }
        }
    }
    /// Stop; Capture and Forge then work out the notes (`done` when finished, on the main thread).
    func stop(done: @escaping () -> Void = {}) {
        looker?.cancel(); looker = nil
        let n = self.n
        q.async {
            let more = n.stop()
            DispatchQueue.main.async { self.active = false }
            if more { n.finish() }
            DispatchQueue.main.async { self.ui?.invalidate(); self.ui = nil; self.tick += 1; done() }
        }
    }
    func cancel() {
        looker?.cancel(); looker = nil
        q.async { self.n.cancel(); DispatchQueue.main.async { self.active = false; self.ui?.invalidate(); self.ui = nil; self.tick += 1 } }
    }

    // the idea, played back on the block it will go to
    private var playing: [DispatchWorkItem] = []
    func playIdea(bpm: Int, notes: [KotlinInt]) {
        stopIdea()
        let s = IosSession.shared.session, id = n.targetEngine().id
        let msPerTick = 60000.0 / Double(bpm) / 96.0
        let v = notes.map { Int(truncating: $0) }
        for k in 0..<(v.count / 3) {
            let tick = v[k * 3], dur = v[k * 3 + 1], note = v[k * 3 + 2]
            let key = Int32(0x7D00_0100 + k)
            let on = DispatchWorkItem { s.noteOnId(id: id, key: key, note: Int32(note), vel: 0.8) }
            let off = DispatchWorkItem { s.noteOffId(id: id, key: key) }
            playing += [on, off]
            DispatchQueue.main.asyncAfter(deadline: .now() + Double(tick) * msPerTick / 1000, execute: on)
            DispatchQueue.main.asyncAfter(deadline: .now() + (Double(tick) + max(Double(dur), 90 / msPerTick)) * msPerTick / 1000, execute: off)
        }
    }
    func stopIdea() {
        playing.forEach { $0.cancel() }; playing = []
        let s = IosSession.shared.session, id = n.targetEngine().id
        for k in 0..<96 { s.noteOffId(id: id, key: Int32(0x7D00_0100 + k)) }
    }
}

private let noteNames = ["C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"]
private func noteText(_ m: Int) -> String { m < 0 ? "–" : noteNames[m % 12] + "\(m / 12 - 1)" }

/// NOODLE: sing or play one note at a time. Capture makes a clip; Live plays a block by voice;
/// Noodle Forge sets the tempo and scale from a count-in and an idea.
struct NoodlePanel: View {
    let close: () -> Void
    let forge: () -> Void
    @ObservedObject private var nd = Noodle.shared
    @State private var settings = false
    var body: some View {
        let n = nd.n
        let _ = nd.tick
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("NOODLER · VOICE TO NOTES").font(Look.head(10)).foregroundColor(Look.ink)
                Spacer()
                Key(title: "✕", color: Look.red) { if nd.active { nd.cancel() }; close() }
            }
            if nd.active {
                HStack(alignment: .firstTextBaseline, spacing: 10) {
                    Text(noteText(Int(n.noteNow))).font(Look.head(24)).foregroundColor(Look.ink)
                    Text(n.caught().suffix(10).map { noteText(Int(truncating: $0)) }.joined(separator: " ")).font(Look.body(13)).foregroundColor(Look.deep).lineLimit(1)
                }
                LevelBar(db: n.levelDb, gate: n.sensitivity)
                Key(title: n.mode == .live ? "■ STOP" : "■ DONE: MAKE THE CLIP", color: Look.green) { nd.stop() }
            } else if n.working {
                Text("Listening back carefully…").font(Look.body(14)).foregroundColor(Look.deep)
                ProgressView(value: Double(n.workProgress))
            } else {
                Text("Plays and writes to " + n.targetTitle()).font(Look.body(13)).foregroundColor(Look.deep)
                HStack(spacing: 6) {
                    Key(title: "CAPTURE", color: Look.green) { nd.start(.capture) }
                    Key(title: "LIVE", color: Look.yellow) { nd.start(.live) }
                    Key(title: "FORGE…", color: Look.purple) { forge() }
                    Key(title: "⚙", color: Look.purple, on: settings) { settings.toggle() }
                }
                if !n.message.isEmpty { Text(n.message).font(Look.body(12)).foregroundColor(Look.deep).fixedSize(horizontal: false, vertical: true) }
                Text("Capture: sing an idea, then DONE: it becomes a clip. Live: a block follows your voice (wear headphones). Forge: four claps for the tempo, then the idea sets the key.")
                    .font(Look.body(11)).foregroundColor(Look.deep).fixedSize(horizontal: false, vertical: true)
            }
            if settings && !nd.active { NoodleSettings() }
        }
        .padding(10).frame(width: 330).plate()
    }
}

struct LevelBar: View {
    let db: Float
    let gate: Float
    var body: some View {
        GeometryReader { g in
            ZStack(alignment: .leading) {
                Rectangle().fill(Look.faceD)
                Rectangle().fill(db > gate ? Look.green : Look.deep).frame(width: g.size.width * CGFloat(max(0, min(1, (db + 72) / 72))))
                Rectangle().fill(Look.ink).frame(width: 2).offset(x: g.size.width * CGFloat((gate + 72) / 72))
            }
        }.frame(height: 8)
    }
}

struct NoodleSettings: View {
    @ObservedObject private var nd = Noodle.shared
    var body: some View {
        let n = nd.n
        let _ = nd.tick
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 6) {
                Stepper5(label: "THRESHOLD", value: "\(Int(n.sensitivity)) dB") { d in n.sensitivity = max(-72, min(-12, n.sensitivity + Float(d) * 3)); nd.save() }
                Stepper5(label: "OCTAVE", value: "\(n.octave >= 0 ? "+" : "")\(n.octave)") { d in n.octave = max(-2, min(2, n.octave + Int32(d))); nd.save() }
            }
            HStack(spacing: 6) {
                Stepper5(label: "SURE", value: "\(Int(n.confidence * 100))%") { d in n.confidence = max(0.5, min(0.95, n.confidence + Float(d) * 0.05)); nd.save() }
                Stepper5(label: "HOLD", value: "\(n.settleMs) ms") { d in n.settleMs = max(20, min(250, n.settleMs + Int32(d) * 10)); nd.save() }
            }
            HStack(spacing: 6) {
                Stepper5(label: "STICK", value: "\(n.stickCents)¢") { d in n.stickCents = max(50, min(95, n.stickCents + Int32(d) * 5)); nd.save() }
                Stepper5(label: "SHORTEST", value: "\(n.shortestMs) ms") { d in n.shortestMs = max(40, min(400, n.shortestMs + Int32(d) * 10)); nd.save() }
            }
            HStack(spacing: 6) {
                Key(title: "SNAP TO SCALE", color: Look.green, on: n.snap) { n.snap.toggle(); nd.save() }
                Stepper5(label: "GRID", value: ["off", "1/16", "1/8"][Int(n.quantize) % 3]) { d in n.quantize = (n.quantize + Int32(d) + 3) % 3; nd.save() }
            }
            Text("Threshold: how loud a note must be. Sure: how clear the pitch must be. Hold: how long a note must last to count. Stick: how far the voice must move to change note (higher rides through slides and vibrato).")
                .font(Look.body(11)).foregroundColor(Look.deep).fixedSize(horizontal: false, vertical: true)
        }
    }
}

/// Noodle Forge: 1 count four steady beats, 2 sing or play the idea, 3 choose the scale and keep it.
struct ForgeView: View {
    let close: () -> Void
    enum St { case ready, count, idea, working, result, fail, done }
    @ObservedObject private var nd = Noodle.shared
    @State private var st = St.ready
    @State private var pick = 0
    @State private var said = ""
    var body: some View {
        let n = nd.n
        let _ = nd.tick
        VStack(spacing: 14) {
            HStack {
                Text("NOODLE FORGE").font(Look.head(14)).foregroundColor(Look.ink)
                Spacer()
                ForEach(Array(["1 Beat", "2 Idea", "3 Scale"].enumerated()), id: \.offset) { i, t in
                    let at: Int = { switch st { case .ready: return 0; case .count: return 1; case .idea, .working: return 2; default: return 3 } }()
                    Text(t).font(Look.head(9)).padding(6).foregroundColor(Look.ink).plate(at == i + 1 ? Look.hi : Look.face)
                }
                Key(title: "✕", color: Look.red) { nd.stopIdea(); if nd.active { nd.cancel() }; close() }
            }
            Spacer(minLength: 0)
            switch st {
            case .ready:
                big("Clap, tap or click four steady beats: that sets the tempo. Then sing or play your idea, one note at a time. Its notes set the key and scale, and it becomes a clip on \(n.targetTitle()).")
                Key(title: "START", color: Look.green, minWidth: 160) { nd.start(.forge); st = .count }
            case .count:
                HStack(spacing: 14) { ForEach(0..<4, id: \.self) { i in Circle().fill(i < Int(n.beatsLit) ? Look.yellow : Look.faceD).frame(width: 40, height: 40) } }
                big(n.countHint.isEmpty ? "Four steady beats…" : n.countHint)
                LevelBar(db: n.levelDb, gate: n.sensitivity).frame(maxWidth: 400)
                Key(title: "START OVER", color: Look.red) { nd.cancel(); DispatchQueue.main.asyncAfter(deadline: .now() + 0.1) { nd.start(.forge) } }
                    .onChange(of: n.phase) { p in if p == 1 { st = .idea } }
            case .idea:
                Text("\(Int(n.countBpm.rounded())) BPM").font(Look.head(30)).foregroundColor(Look.ink)
                Text(noteText(Int(n.noteNow))).font(Look.head(24)).foregroundColor(Look.deep)
                Text(n.caught().suffix(14).map { noteText(Int(truncating: $0)) }.joined(separator: " ")).font(Look.body(15)).foregroundColor(Look.deep)
                LevelBar(db: n.levelDb, gate: n.sensitivity).frame(maxWidth: 400)
                Key(title: "DONE", color: Look.green, minWidth: 160) {
                    st = .working
                    nd.stop { if n.resultBpm() > 0 { pick = 0; st = .result } else { said = n.message; st = .fail } }
                }
            case .working:
                big("Listening back carefully…")
                ProgressView(value: Double(n.workProgress)).frame(maxWidth: 400)
            case .result:
                Text("\(n.resultBpm()) BPM · \(n.resultNoteCount()) notes").font(Look.head(16)).foregroundColor(Look.ink)
                if abs(n.resultCents()) >= 8 { Text("You were about \(abs(n.resultCents())) cents \(n.resultCents() < 0 ? "flat" : "sharp"); it's been put right.").font(Look.body(13)).foregroundColor(Look.deep) }
                Text(n.resultSure() ? "It's clearly this one:" : "These fit what you sang (• = notes you sang). Pick one:").font(Look.body(14)).foregroundColor(Look.deep)
                ScrollView {
                    VStack(spacing: 4) {
                        ForEach(0..<Int(n.resultCandCount()), id: \.self) { i in
                            Button { pick = i } label: {
                                HStack { Text(n.resultCandName(i: Int32(i))).font(Look.head(11)); Spacer(); Text(n.resultCandNotes(i: Int32(i))).font(Look.body(13)) }
                                    .foregroundColor(Look.ink).padding(8).plate(pick == i ? Look.hi : Look.face)
                            }.buttonStyle(.plain)
                        }
                    }
                }.frame(maxWidth: 520, maxHeight: 220)
                HStack(spacing: 8) {
                    Key(title: "▶ HEAR IT", color: Look.yellow) { nd.playIdea(bpm: Int(n.resultBpm()), notes: n.resultNotes()) }
                    Key(title: "TRY AGAIN", color: Look.red) { nd.stopIdea(); st = .ready }
                    Key(title: "KEEP IT", color: Look.green, minWidth: 120) { nd.stopIdea(); said = n.keep(cand: Int32(pick)); st = .done }
                }
                Text("Keeping it sets the project's tempo and scale.").font(Look.body(11)).foregroundColor(Look.deep)
            case .fail:
                big(said)
                Key(title: "TRY AGAIN", color: Look.green) { st = .ready }
            case .done:
                big(said)
                Key(title: "BACK TO THE STUDIO", color: Look.green) { close() }
            }
            Spacer(minLength: 0)
        }
        .padding(16)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Look.face.ignoresSafeArea())
    }
    private func big(_ t: String) -> some View {
        Text(t).font(Look.body(17)).foregroundColor(Look.ink).multilineTextAlignment(.center).frame(maxWidth: 520).fixedSize(horizontal: false, vertical: true)
    }
}
