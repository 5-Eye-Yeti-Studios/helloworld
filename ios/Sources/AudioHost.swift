import AVFoundation
import Shared

/// Drives the shared Kotlin sound core from AVAudioEngine: a source node whose
/// render callback asks `IosAudio` for each buffer (two non-interleaved channels).
final class AudioHost {
    static let shared = AudioHost()
    private let engine = AVAudioEngine()
    private var source: AVAudioSourceNode?
    private var outRate: Double = 48_000
    private var inputOn = false

    func start() {
        guard source == nil else { return }
        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(.playback, mode: .default, options: [])
        try? session.setPreferredIOBufferDuration(0.005)
        try? session.setActive(true)
        let rate = session.sampleRate > 0 ? session.sampleRate : 48_000
        IosAudio.shared.configure(sampleRate: rate)
        outRate = rate
        guard let format = AVAudioFormat(standardFormatWithSampleRate: rate, channels: 2) else { return }
        let node = AVAudioSourceNode(format: format) { _, _, frameCount, audioBufferList -> OSStatus in
            let buffers = UnsafeMutableAudioBufferListPointer(audioBufferList)
            guard buffers.count >= 2,
                  let left = buffers[0].mData?.assumingMemoryBound(to: Float.self),
                  let right = buffers[1].mData?.assumingMemoryBound(to: Float.self) else { return noErr }
            IosAudio.shared.render(left: left, right: right, frames: Int32(frameCount))
            JamRing.current?.write(left, right, Int(frameCount))
            return noErr
        }
        engine.attach(node)
        engine.connect(node, to: engine.mainMixerNode, format: format)
        do { try engine.start() } catch { print("Audio didn't start: \(error)") }
        source = node
        // after a call or an alarm: take the audio session back and restart the engine
        NotificationCenter.default.addObserver(forName: AVAudioSession.interruptionNotification, object: nil, queue: .main) { [weak self] note in
            guard let raw = note.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt,
                  AVAudioSession.InterruptionType(rawValue: raw) == .ended else { return }
            try? AVAudioSession.sharedInstance().setActive(true)
            if self?.engine.isRunning == false { try? self?.engine.start() }
        }
        // headphones or an interface plugged in or pulled out: the engine stops itself; start it again
        NotificationCenter.default.addObserver(forName: .AVAudioEngineConfigurationChange, object: engine, queue: .main) { [weak self] _ in
            if self?.engine.isRunning == false { try? self?.engine.start() }
        }
    }

    /// Starts listening to the microphone (or an interface): the audio switches to play-and-record
    /// (still out of the speaker, or headphones), and `feed` hears every input buffer (the first input,
    /// at the app's rate). False if the input couldn't be opened.
    func enableInput(feed: @escaping (UnsafeMutablePointer<Float>, Int) -> Void) -> Bool {
        if inputOn { return true }
        let session = AVAudioSession.sharedInstance()
        engine.stop()
        do {
            try session.setCategory(.playAndRecord, mode: .default, options: [.defaultToSpeaker, .allowBluetoothA2DP])
            try session.setActive(true)
        } catch { try? engine.start(); return false }
        let input = engine.inputNode
        let format = input.outputFormat(forBus: 0)
        guard format.sampleRate > 0, format.channelCount > 0 else { try? engine.start(); return false }
        // the same rate as the app (the session runs input and output at one rate); otherwise resample here
        let k = format.sampleRate / outRate
        var scratch = [Float](repeating: 0, count: 8192)
        input.installTap(onBus: 0, bufferSize: 512, format: format) { buf, _ in
            guard let ch = buf.floatChannelData?[0] else { return }
            let n = Int(buf.frameLength)
            if abs(k - 1) < 0.001 { feed(ch, n); return }
            let m = min(scratch.count, Int(Double(n) / k))
            for i in 0..<m { let p = Double(i) * k; let j = min(Int(p), n - 1); scratch[i] = ch[j] }
            scratch.withUnsafeMutableBufferPointer { feed($0.baseAddress!, m) }
        }
        engine.prepare()
        do { try engine.start() } catch { input.removeTap(onBus: 0); return false }
        inputOn = true
        return true
    }
}
