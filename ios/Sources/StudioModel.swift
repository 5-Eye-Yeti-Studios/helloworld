import SwiftUI
import AVFoundation
import CoreMIDI
import Shared

/// The open studio, for SwiftUI: the shared session (the same controller as Android's), redrawn when
/// it changes, with its messages shown for a moment.
final class StudioModel: ObservableObject {
    static let shared = StudioModel()
    let s: Session = IosSession.shared.session
    @Published var tick = 0
    @Published var message: String?
    @Published var songFile: URL?
    private var hide: DispatchWorkItem?

    private init() {
        IosSession.shared.documents = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].path
        IosSession.shared.onChanged = { [weak self] in self?.tick += 1 }
        IosSession.shared.onMessage = { [weak self] m in self?.say(m) }
        IosSession.shared.onAmpsChanged = { AmpLibrary.prepareAll() }
        IosSession.shared.onSong = { [weak self] path in self?.songFile = URL(fileURLWithPath: path) }
        MidiIn.shared.start()
    }
    func say(_ m: String) {
        message = m; hide?.cancel()
        let w = DispatchWorkItem { [weak self] in self?.message = nil }
        hide = w; DispatchQueue.main.asyncAfter(deadline: .now() + 3.5, execute: w)
    }
    func refresh() { tick += 1 }
}

/// The microphone (or an interface's inputs), opened when something needs it: it feeds the session's
/// takes and monitoring, and records sounds for the samplers.
final class MicIn {
    static let shared = MicIn()
    private(set) var open = false
    private var sampling: [Float]?
    private var samplingDone: (([Float]) -> Void)?
    /// Anything else listening to the input (the tuner, Noodle Forge), on the audio input thread.
    var tap: ((UnsafePointer<Float>, Int) -> Void)?

    /// Asks for the microphone (once), then switches the audio to play-and-record and starts listening.
    func ensure(_ then: @escaping (Bool) -> Void) {
        if open { then(true); return }
        AVAudioSession.sharedInstance().requestRecordPermission { ok in
            DispatchQueue.main.async {
                guard ok else { StudioModel.shared.say("Allow the microphone in Settings to record"); then(false); return }
                self.open = AudioHost.shared.enableInput { p, n in
                    IosSession.shared.micFeed(p: p, n: Int32(n))
                    IosSession.shared.noodleFeed(p: p, n: Int32(n))
                    if self.sampling != nil { self.sampling!.append(contentsOf: UnsafeBufferPointer(start: p, count: n)) }
                    self.tap?(p, n)
                }
                IosSession.shared.micOpen = self.open
                then(self.open)
            }
        }
    }

    var recordingSample: Bool { sampling != nil }
    /// Records a sound for a sampler block or a Pickup pad until `stopSample()`.
    func startSample(done: @escaping ([Float]) -> Void) {
        ensure { ok in guard ok else { return }; self.sampling = []; self.samplingDone = done }
    }
    func stopSample() {
        guard let d = sampling else { return }
        sampling = nil
        // trim the quiet ends a little
        var a = 0, b = d.count
        while a < b && abs(d[a]) < 0.01 { a += 1 }
        while b > a && abs(d[b - 1]) < 0.01 { b -= 1 }
        samplingDone?(Array(d[max(0, a - 480)..<min(d.count, b + 2400)]))
        samplingDone = nil
    }
}

/// Sounds from the Files app (any format iOS reads), made mono at the app's sample rate.
enum SoundFile {
    static func load(_ url: URL, into block: String, pad: Int) {
        let access = url.startAccessingSecurityScopedResource()
        defer { if access { url.stopAccessingSecurityScopedResource() } }
        guard let f = try? AVAudioFile(forReading: url), let buf = AVAudioPCMBuffer(pcmFormat: f.processingFormat, frameCapacity: AVAudioFrameCount(min(f.length, 48_000 * 60 * 3))) else {
            StudioModel.shared.say("That file couldn't be read"); return
        }
        do { try f.read(into: buf) } catch { StudioModel.shared.say("That file couldn't be read"); return }
        guard let ch = buf.floatChannelData else { return }
        let n = Int(buf.frameLength), chans = Int(buf.format.channelCount)
        var mono = [Float](repeating: 0, count: n)
        for c in 0..<chans { let p = ch[c]; for i in 0..<n { mono[i] += p[i] / Float(chans) } }
        // to the app's rate (linear, fine for samples)
        let k = f.processingFormat.sampleRate / Double(IosSession.shared.sampleRate)
        if abs(k - 1) > 0.001 {
            let m = Int(Double(n) / k)
            mono = (0..<m).map { i in let p = Double(i) * k; let j = Int(p); let fr = Float(p - Double(j)); let a = mono[min(j, n - 1)], b = mono[min(j + 1, n - 1)]; return a + (b - a) * fr }
        }
        let name = url.deletingPathExtension().lastPathComponent
        mono.withUnsafeMutableBufferPointer { p in IosSession.shared.loadSample(blockId: block, pad: Int32(pad), p: p.baseAddress!, n: Int32(p.count), name: name) }
    }
    static func set(_ d: [Float], block: String, pad: Int, name: String) {
        var m = d
        guard m.count > 64 else { StudioModel.shared.say("Nothing was heard"); return }
        m.withUnsafeMutableBufferPointer { p in IosSession.shared.loadSample(blockId: block, pad: Int32(pad), p: p.baseAddress!, n: Int32(p.count), name: name) }
    }
}

/// MIDI keyboards and pad controllers (USB, Bluetooth, network): notes play the block in front.
final class MidiIn {
    static let shared = MidiIn()
    private var client = MIDIClientRef()
    private var port = MIDIPortRef()
    private(set) var sources = 0

    func start() {
        guard client == 0 else { return }
        MIDIClientCreateWithBlock("5 Eye Yeti" as CFString, &client) { [weak self] _ in DispatchQueue.main.async { self?.connectAll() } }
        MIDIInputPortCreateWithBlock(client, "In" as CFString, &port) { list, _ in
            var packet = list.pointee.packet
            for _ in 0..<list.pointee.numPackets {
                let len = Int(packet.length)
                let bytes: [UInt8] = withUnsafeBytes(of: packet.data) { Array($0.prefix(len)) }
                MidiIn.parse(bytes)
                packet = MIDIPacketNext(&packet).pointee
            }
        }
        connectAll()
    }
    private func connectAll() {
        sources = MIDIGetNumberOfSources()
        for i in 0..<sources { MIDIPortConnectSource(port, MIDIGetSource(i), nil) }
    }
    /// Note on and off (running status and other messages are skipped).
    private static func parse(_ b: [UInt8]) {
        let s = IosSession.shared.session
        var i = 0
        while i < b.count {
            let status = b[i] & 0xF0, ch = b[i] & 0x0F
            if (status == 0x90 || status == 0x80) && i + 2 < b.count {
                let note = Int32(b[i + 1] & 0x7F), vel = Int32(b[i + 2] & 0x7F)
                let key = Int32(0x4000_0000) | (Int32(ch) << 8) | note
                if status == 0x90 && vel > 0 { s.midiOn(key: key, note: note, vel: Float(vel) / 127) } else { s.midiOff(key: key) }
                i += 3
            } else { i += 1 }
        }
    }
}
