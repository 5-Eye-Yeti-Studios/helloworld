import AVFoundation
import Shared

/// Little Eye Yeti's sound on the iPhone: AVAudioEngine asks the shared Kotlin instruments
/// (`IosKids`) for every buffer, and the microphone feeds the sampler's recordings.
final class KidsAudio {
    static let shared = KidsAudio()
    private let engine = AVAudioEngine()
    private var source: AVAudioSourceNode?
    private let kids = IosKids.shared

    enum RecState { case idle, countIn(Int), recording }
    /// What the record button shows (read on the main thread).
    private(set) var rec: RecState = .idle
    private var countTimer: Timer?
    private var micRate: Double = 48_000
    private var stopAsked = false

    func start() {
        guard source == nil else { return }
        let session = AVAudioSession.sharedInstance()
        // play and record, out of the speaker unless headphones are in (asking for the microphone only when recording)
        try? session.setCategory(.playAndRecord, mode: .default, options: [.defaultToSpeaker, .allowBluetoothA2DP])
        try? session.setPreferredIOBufferDuration(0.005)
        try? session.setActive(true)
        let rate = session.sampleRate > 0 ? session.sampleRate : 48_000
        kids.sampleDir = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first?.path ?? ""
        kids.configure(sampleRate: rate)
        guard let format = AVAudioFormat(standardFormatWithSampleRate: rate, channels: 2) else { return }
        let node = AVAudioSourceNode(format: format) { _, _, frameCount, audioBufferList -> OSStatus in
            let buffers = UnsafeMutableAudioBufferListPointer(audioBufferList)
            guard buffers.count >= 2,
                  let left = buffers[0].mData?.assumingMemoryBound(to: Float.self),
                  let right = buffers[1].mData?.assumingMemoryBound(to: Float.self) else { return noErr }
            IosKids.shared.render(left: left, right: right, frames: Int32(frameCount))
            return noErr
        }
        engine.attach(node)
        engine.connect(node, to: engine.mainMixerNode, format: format)
        do { try engine.start() } catch { print("Audio didn't start: \(error)") }
        source = node
        checkSpeaker()
        NotificationCenter.default.addObserver(forName: AVAudioSession.interruptionNotification, object: nil, queue: .main) { [weak self] note in
            guard let raw = note.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt,
                  AVAudioSession.InterruptionType(rawValue: raw) == .ended else { return }
            try? AVAudioSession.sharedInstance().setActive(true)
            if self?.engine.isRunning == false { try? self?.engine.start() }
        }
        NotificationCenter.default.addObserver(forName: AVAudioSession.routeChangeNotification, object: nil, queue: .main) { [weak self] _ in self?.checkSpeaker() }
        NotificationCenter.default.addObserver(forName: .AVAudioEngineConfigurationChange, object: engine, queue: .main) { [weak self] _ in
            if self?.engine.isRunning == false { try? self?.engine.start() }
        }
    }

    /// Out of the phone's own speaker, the limiter leaves a little more room.
    private func checkSpeaker() {
        let outs = AVAudioSession.sharedInstance().currentRoute.outputs
        kids.speaker = outs.contains { $0.portType == .builtInSpeaker || $0.portType == .builtInReceiver }
    }

    // ------------------------------------------------------------------ recording

    /// The record button: four ticks count in, then it records until a tap, 3 quiet seconds, or 10 seconds.
    /// `done` hears whether something was heard (and is on the keys now).
    func recordTapped(done: @escaping (Bool) -> Void) {
        switch rec {
        case .countIn:
            countTimer?.invalidate(); countTimer = nil; rec = .idle
        case .recording:
            stopAsked = true
        case .idle:
            AVAudioSession.sharedInstance().requestRecordPermission { ok in
                DispatchQueue.main.async {
                    guard ok else { done(false); return }
                    self.countIn(done: done)
                }
            }
        }
    }

    private func countIn(done: @escaping (Bool) -> Void) {
        var beat = 4
        rec = .countIn(4); kids.tick(accent: true)
        countTimer = Timer.scheduledTimer(withTimeInterval: 0.5, repeats: true) { [weak self] t in
            guard let self = self else { t.invalidate(); return }
            beat -= 1
            if beat >= 1 { self.rec = .countIn(beat); self.kids.tick(accent: false) }
            else { t.invalidate(); self.countTimer = nil; self.beginRecording(done: done) }
        }
    }

    private func beginRecording(done: @escaping (Bool) -> Void) {
        stopAsked = false
        // the input joins the running engine: stop it a moment, add the microphone's tap, start again
        engine.stop()
        let input = engine.inputNode
        let format = input.outputFormat(forBus: 0)
        micRate = format.sampleRate > 0 ? format.sampleRate : 48_000
        kids.takeStart(micRate: micRate)
        rec = .recording
        var finished = false
        input.installTap(onBus: 0, bufferSize: 1024, format: format) { [weak self] buffer, _ in
            guard let self = self, !finished, let ch = buffer.floatChannelData?[0] else { return }
            let ended = self.kids.takeFeed(p: ch, n: Int32(buffer.frameLength)) || self.stopAsked
            if ended {
                finished = true
                DispatchQueue.main.async { self.endRecording(done: done) }
            }
        }
        engine.prepare()
        do { try engine.start() } catch { input.removeTap(onBus: 0); rec = .idle; kids.takeCancel(); try? engine.start(); done(false) }
    }

    private func endRecording(done: @escaping (Bool) -> Void) {
        engine.inputNode.removeTap(onBus: 0)
        let ok = kids.takeFinish(micRate: micRate)
        rec = .idle
        done(ok)
    }

    var level: Float { kids.takeLevel() }
    var seconds: Float { kids.takeSeconds() }
}
