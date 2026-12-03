import SwiftUI
import Shared

/// Listens to the microphone (or an interface's input) and finds the pitch (YIN), off the audio thread.
final class TunerEngine: ObservableObject {
    static let shared = TunerEngine()
    @Published var hz: Float = 0
    @Published var level: Float = 0
    @Published var a4: Float = UserDefaults.standard.object(forKey: "tunerA4") as? Float ?? 440 { didSet { UserDefaults.standard.set(a4, forKey: "tunerA4") } }
    /// Quieter than this (dB) it doesn't try.
    @Published var gateDb: Float = UserDefaults.standard.object(forKey: "tunerGate") as? Float ?? -48 { didSet { UserDefaults.standard.set(gateDb, forKey: "tunerGate") } }
    private var ring = [Float](repeating: 0, count: 8192)
    private var w = 0
    private let lock = NSLock()
    private var timer: Timer?
    private var smooth: Float = 0

    func start() {
        MicIn.shared.ensure { ok in
            guard ok else { return }
            MicIn.shared.tap = { [weak self] p, n in
                guard let self else { return }
                self.lock.lock()
                for i in 0..<n { self.ring[self.w] = p[i]; self.w = (self.w + 1) & 8191 }
                self.lock.unlock()
            }
            self.timer?.invalidate()
            self.timer = Timer.scheduledTimer(withTimeInterval: 0.08, repeats: true) { [weak self] _ in self?.tick() }
        }
    }
    func stop() { timer?.invalidate(); timer = nil; MicIn.shared.tap = nil; hz = 0 }

    private func tick() {
        let n = 4096
        lock.lock()
        var x = [Float](repeating: 0, count: n / 2)
        // half rate (pairs averaged): plenty for 38 Hz to 1.4 kHz
        for i in 0..<(n / 2) { let k = (w - n + i * 2) & 8191; x[i] = (ring[k] + ring[(k + 1) & 8191]) * 0.5 }
        lock.unlock()
        let rate = Float(IosSession.shared.sampleRate) / 2
        DispatchQueue.global(qos: .userInitiated).async {
            let (f, rms) = TunerEngine.detect(x, rate: rate, gate: powf(10, self.gateDb / 20))
            DispatchQueue.main.async {
                self.level = rms
                if f > 0 { self.smooth = self.smooth > 0 && abs(12 * log2(f / self.smooth)) < 0.5 ? self.smooth + (f - self.smooth) * 0.35 : f; self.hz = self.smooth }
                else if rms < powf(10, self.gateDb / 20) { self.hz = 0; self.smooth = 0 }
            }
        }
    }

    /// YIN: the pitch in Hz (0 when nothing clear is there) and the loudness.
    static func detect(_ x: [Float], rate: Float, gate: Float) -> (Float, Float) {
        let n = x.count
        var rms: Float = 0; for v in x { rms += v * v }; rms = sqrtf(rms / Float(n))
        if rms < gate { return (0, rms) }
        let tauMax = min(n / 2, Int(rate / 38)), tauMin = max(2, Int(rate / 1400))
        let w = n - tauMax
        var d = [Float](repeating: 0, count: tauMax + 1)
        x.withUnsafeBufferPointer { p in
            for tau in 1...tauMax { var s: Float = 0; for i in 0..<w { let e = p[i] - p[i + tau]; s += e * e }; d[tau] = s }
        }
        var run: Float = 0; d[0] = 1
        for tau in 1...tauMax { run += d[tau]; d[tau] = run > 0 ? d[tau] * Float(tau) / run : 1 }
        var best = -1
        for tau in tauMin..<tauMax where d[tau] < 0.12 { var t = tau; while t + 1 < tauMax && d[t + 1] < d[t] { t += 1 }; best = t; break }
        if best < 0 { var mn: Float = 1; for tau in tauMin..<tauMax where d[tau] < mn { mn = d[tau]; best = tau }; if mn > 0.3 { return (0, rms) } }
        let a0 = d[best - 1], b0 = d[best], c0 = d[min(best + 1, tauMax)]
        let den = a0 - 2 * b0 + c0
        let shift: Float = abs(den) > 1e-9 ? 0.5 * (a0 - c0) / den : 0
        return (rate / (Float(best) + shift), rms)
    }
}

/// The tuner: a small floating window over the studio (drag it out of the way). The note, how many
/// cents sharp or flat (green when within 5), the frequency; A4 reference and how loud it must be.
struct TunerPanel: View {
    let close: () -> Void
    @ObservedObject private var t = TunerEngine.shared
    @State private var offset = CGSize.zero
    @State private var dragStart = CGSize.zero
    private static let names = ["C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"]

    var body: some View {
        let midi = t.hz > 0 ? 69 + 12 * log2(Double(t.hz / t.a4)) : 0
        let near = Int(midi.rounded())
        let cents = t.hz > 0 ? (midi - Double(near)) * 100 : 0
        VStack(spacing: 6) {
            HStack {
                Text("TUNER · INPUT").font(Look.head(10)).foregroundColor(Look.ink)
                Spacer()
                Key(title: "✕", color: Look.red) { t.stop(); close() }
            }
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Text(t.hz > 0 ? TunerPanel.names[((near % 12) + 12) % 12] + "\(near / 12 - 1)" : "–").font(Look.head(26)).foregroundColor(abs(cents) < 5 && t.hz > 0 ? Look.green : Look.ink)
                Text(t.hz > 0 ? String(format: "%+.0f cents · %.1f Hz", cents, t.hz) : "play or sing a note").font(Look.body(13)).foregroundColor(Look.deep)
            }
            Canvas { ctx, size in
                ctx.fill(Path(CGRect(origin: .zero, size: size)), with: .color(Look.faceD))
                for c in stride(from: -50, through: 50, by: 10) {
                    let x = size.width / 2 + CGFloat(c) / 50 * (size.width / 2 - 6)
                    ctx.fill(Path(CGRect(x: x, y: c == 0 ? 0 : size.height * 0.4, width: c == 0 ? 2 : 1, height: size.height)), with: .color(Look.ink.opacity(0.5)))
                }
                if t.hz > 0 {
                    let x = size.width / 2 + CGFloat(max(-50, min(50, cents))) / 50 * (size.width / 2 - 6)
                    ctx.fill(Path(CGRect(x: x - 3, y: 0, width: 6, height: size.height)), with: .color(abs(cents) < 5 ? Look.green : Look.red))
                }
            }
            .frame(height: 26)
            HStack(spacing: 6) {
                Stepper5(label: "A4", value: "\(Int(t.a4))") { d in t.a4 = max(415, min(466, t.a4 + Float(d))) }
                Stepper5(label: "GATE", value: "\(Int(t.gateDb)) dB") { d in t.gateDb = max(-72, min(-24, t.gateDb + Float(d) * 3)) }
            }
            // how loud the input is, against the gate
            GeometryReader { g in
                let db = 20 * log10(max(t.level, 1e-5))
                ZStack(alignment: .leading) {
                    Rectangle().fill(Look.faceD)
                    Rectangle().fill(db > t.gateDb ? Look.green : Look.deep).frame(width: g.size.width * CGFloat(max(0, min(1, (db + 72) / 72))))
                    Rectangle().fill(Look.ink).frame(width: 2).offset(x: g.size.width * CGFloat((t.gateDb + 72) / 72))
                }
            }.frame(height: 6)
        }
        .padding(10).frame(width: 300).plate()
        .offset(x: offset.width, y: offset.height)
        .gesture(DragGesture().onChanged { v in offset = CGSize(width: dragStart.width + v.translation.width, height: dragStart.height + v.translation.height) }.onEnded { _ in dragStart = offset })
        .onAppear { t.start() }
        .onDisappear { t.stop() }
    }
}
