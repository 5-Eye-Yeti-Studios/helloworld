import SwiftUI
import AVFoundation
import Shared

/// The master mix, handed from the audio thread to the jam's encoder (one writer, one reader, no locks).
final class JamRing {
    /// Set while leading: the render callback copies the mix in.
    static var current: JamRing?
    private let cap: Int
    private let buf: UnsafeMutablePointer<Float>
    private var w = 0, r = 0
    init(frames: Int) { cap = frames; buf = .allocate(capacity: frames * 2); buf.initialize(repeating: 0, count: frames * 2) }
    deinit { buf.deallocate() }
    /// Audio thread. Drops the oldest sound if the reader falls behind.
    func write(_ l: UnsafePointer<Float>, _ rr: UnsafePointer<Float>, _ n: Int) {
        var wi = w
        for i in 0..<n { let k = (wi % cap) * 2; buf[k] = l[i]; buf[k + 1] = rr[i]; wi += 1 }
        w = wi
        if wi - r > cap { r = wi - cap }
    }
    var available: Int { w - r }
    /// `n` frames into two channel buffers (only call when `available >= n`).
    func read(_ l: UnsafeMutablePointer<Float>, _ rr: UnsafeMutablePointer<Float>, _ n: Int) {
        var ri = r
        for i in 0..<n { let k = (ri % cap) * 2; l[i] = buf[k]; rr[i] = buf[k + 1]; ri += 1 }
        r = ri
    }
}

/// Jamming over the internet, like a private radio broadcast (the same relay and packets as the
/// Android app, so an iPhone and an Android phone can jam together). Two phones meet at the relay with
/// a one-time code. The leader's mix goes out as AAC in half-second packets, a few seconds behind; the
/// follower listens and can send "Hey, wait!" or "My turn!", which the leader's phone says aloud.
final class Jam: NSObject, ObservableObject, URLSessionWebSocketDelegate {
    static let shared = Jam()
    enum State { case idle, creating, waiting, connecting, connected }
    enum Role { case lead, follow }

    @Published private(set) var state = State.idle
    @Published private(set) var code: String?
    @Published private(set) var role = Role.lead
    @Published private(set) var myWant = Role.lead
    @Published private(set) var partnerWant = Role.follow
    @Published private(set) var status = ""
    @Published var relay: String = UserDefaults.standard.string(forKey: "jamRelay") ?? "" {
        didSet { let t = relay.trimmingCharacters(in: .whitespaces); UserDefaults.standard.set(t.hasSuffix("/") ? String(t.dropLast()) : t, forKey: "jamRelay") }
    }
    private var relayBase: String { let t = relay.trimmingCharacters(in: .whitespaces); return t.hasSuffix("/") ? String(t.dropLast()) : t }

    private lazy var session = URLSession(configuration: .default, delegate: self, delegateQueue: nil)
    private var ws: URLSessionWebSocketTask?
    private let speech = AVSpeechSynthesizer()
    private var sender: Broadcaster?
    private var listener: Listener?

    private func set(_ st: State, _ msg: String) { DispatchQueue.main.async { self.state = st; self.status = msg } }
    private func notice(_ s: String) { DispatchQueue.main.async { StudioModel.shared.say(s) } }

    // ---- starting and joining
    func start() {
        guard !relayBase.isEmpty, let url = URL(string: relayBase + "/code") else { notice("Set the relay address first"); return }
        guard relayBase.hasPrefix("https://") else { notice("The relay address has to start with https://"); return }
        set(.creating, "Getting a code…")
        var req = URLRequest(url: url); req.httpMethod = "POST"; req.httpBody = Data("{}".utf8)
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        URLSession.shared.dataTask(with: req) { data, resp, err in
            guard let data, (resp as? HTTPURLResponse)?.statusCode == 200,
                  let o = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
                  let code = o["code"] as? String, let key = o["key"] as? String else {
                self.set(.idle, "Couldn't reach the relay (\(err?.localizedDescription ?? "it said no"))"); return
            }
            DispatchQueue.main.async {
                self.code = code; self.role = .lead; self.myWant = .lead; self.partnerWant = .follow
                self.connect(code, key)
                self.set(.waiting, "Share the code. It works once, for 10 minutes.")
            }
        }.resume()
    }

    func join(_ c: String) {
        guard !relayBase.isEmpty else { notice("Set the relay address first"); return }
        guard relayBase.hasPrefix("https://") else { notice("The relay address has to start with https://"); return }
        let clean = c.uppercased().filter { $0.isLetter || $0.isNumber }
        guard clean.count == 8 else { notice("A jam code has 8 letters and numbers"); return }
        code = clean; role = .follow; myWant = .follow; partnerWant = .lead
        set(.connecting, "Joining…")
        connect(clean, nil)
    }

    private func connect(_ code: String, _ key: String?) {
        var s = relayBase.replacingOccurrences(of: "https://", with: "wss://").replacingOccurrences(of: "http://", with: "ws://")
        s += "/ws?code=\(code)" + (key.map { "&key=\($0)" } ?? "")
        guard let url = URL(string: s) else { return }
        let t = session.webSocketTask(with: url)
        ws = t; t.resume(); receive(t)
    }

    private func receive(_ t: URLSessionWebSocketTask) {
        t.receive { [weak self] r in
            guard let self, t === self.ws else { return }
            switch r {
            case .success(.string(let s)):
                if let o = (try? JSONSerialization.jsonObject(with: Data(s.utf8))) as? [String: Any] { DispatchQueue.main.async { self.control(o) } }
                self.receive(t)
            case .success(.data(let d)):
                if self.role == .follow { self.listenerNow().offer(d) }
                self.receive(t)
            case .success: self.receive(t)
            case .failure:
                let code = (t.response as? HTTPURLResponse)?.statusCode ?? 0
                let why = code == 410 ? "That code has expired or been used" : code == 425 ? "The other phone isn't ready yet: try again in a moment" : code == 409 ? "Someone's already using that code" : "The jam ended"
                DispatchQueue.main.async { self.end(why) }
            }
        }
    }

    func leave() { ws?.cancel(with: .normalClosure, reason: nil); end("You left the jam") }

    private func end(_ msg: String) {
        guard state != .idle else { return }
        ws = nil; code = nil
        stopRoles()
        state = .idle; status = msg
        notice(msg)
    }

    // ---- what the two phones say to each other
    private func send(_ o: [String: Any]) {
        guard let d = try? JSONSerialization.data(withJSONObject: o), let s = String(data: d, encoding: .utf8) else { return }
        ws?.send(.string(s)) { _ in }
    }

    private func control(_ o: [String: Any]) {
        switch o["t"] as? String {
        case "joined":
            state = .connected; status = ""
            notice(role == .lead ? "Your partner joined: they're hearing your mix" : "Joined: you're listening to your partner")
            startRole()
        case "say":
            let what = (o["w"] as? String) == "turn" ? "My turn!" : "Hey, wait!"
            speech.speak(AVSpeechUtterance(string: what)); notice("Your partner: \(what)")
        case "want":
            partnerWant = (o["r"] as? String) == "lead" ? .lead : .follow
            let partnerRole: Role = role == .lead ? .follow : .lead
            if partnerWant != partnerRole && myWant == role {
                notice(partnerWant == .lead ? "Your partner wants to lead: switch to Follow to hand it over" : "Your partner wants you to lead: switch to Lead to take over")
            }
            maybeSwap()
        case "bye": end("Your partner left the jam")
        default: break
        }
    }

    /// The follower's two buttons; the leader's phone says them aloud.
    func sayToLeader(turn: Bool) { if role == .follow { send(["t": "say", "w": turn ? "turn" : "wait"]) } }

    /// Switch to leading or following (the swap happens when your partner has switched the other way).
    func want(_ r: Role) {
        guard state == .connected else { return }
        myWant = r
        send(["t": "want", "r": r == .lead ? "lead" : "follow"])
        maybeSwap()
    }

    private func maybeSwap() {
        let partnerRole: Role = role == .lead ? .follow : .lead
        if myWant != role && partnerWant != partnerRole && myWant != partnerWant {
            stopRoles(); role = myWant; startRole()
            notice(role == .lead ? "You're leading now" : "You're following now")
        }
    }

    private func startRole() {
        if role == .lead {
            let b = Broadcaster { [weak self] packet in self?.ws?.send(.data(packet)) { _ in } }
            sender = b; b.start()
        } else { _ = listenerNow() }
    }
    private func stopRoles() { sender?.finish(); sender = nil; listener?.finish(); listener = nil }
    private func listenerNow() -> Listener {
        if let l = listener { return l }
        let l = Listener(); listener = l; return l
    }
}

// ---- the AAC packets: [2][rate: int32][channels: u8][config length: u8][config][frame count: u16] then [length: u16][bytes] per frame (big-endian)

/// The leader: the master mix → AAC → half-second packets.
final class Broadcaster {
    private let out: (Data) -> Void
    private let q = DispatchQueue(label: "jam-send")
    private var timer: DispatchSourceTimer?
    private let ring: JamRing
    private var converter: AVAudioConverter?
    private var inFmt: AVAudioFormat!
    private var outFmt: AVAudioFormat!
    private var frames: [Data] = []
    private var lastSend = Date()
    private let rate: Double
    init(out: @escaping (Data) -> Void) {
        self.out = out
        rate = Double(IosSession.shared.sampleRate)
        ring = JamRing(frames: Int(rate) * 4)
    }
    func start() {
        inFmt = AVAudioFormat(commonFormat: .pcmFormatFloat32, sampleRate: rate, channels: 2, interleaved: false)
        var asbd = AudioStreamBasicDescription(mSampleRate: rate, mFormatID: kAudioFormatMPEG4AAC, mFormatFlags: 2, mBytesPerPacket: 0,
                                               mFramesPerPacket: 1024, mBytesPerFrame: 0, mChannelsPerFrame: 2, mBitsPerChannel: 0, mReserved: 0)
        outFmt = AVAudioFormat(streamDescription: &asbd)
        guard let outFmt, let c = AVAudioConverter(from: inFmt, to: outFmt) else { StudioModel.shared.say("This iPhone couldn't start the AAC encoder"); return }
        c.bitRate = 96_000
        converter = c
        JamRing.current = ring
        let t = DispatchSource.makeTimerSource(queue: q)
        t.schedule(deadline: .now() + 0.05, repeating: .milliseconds(10))
        t.setEventHandler { [weak self] in self?.pump() }
        t.resume(); timer = t
    }
    func finish() { timer?.cancel(); timer = nil; if JamRing.current === ring { JamRing.current = nil } }

    /// AAC's AudioSpecificConfig for LC: what the Android decoder needs as csd-0.
    private var config: Data {
        let rates: [Double] = [96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000]
        let fi = UInt8(rates.firstIndex(of: rate) ?? 3)
        return Data([(2 << 3) | (fi >> 1), ((fi & 1) << 7) | (2 << 3)])
    }

    private func pump() {
        guard let c = converter else { return }
        while ring.available >= 1024 {
            guard let pcm = AVAudioPCMBuffer(pcmFormat: inFmt, frameCapacity: 1024), let ch = pcm.floatChannelData else { return }
            ring.read(ch[0], ch[1], 1024); pcm.frameLength = 1024
            let outBuf = AVAudioCompressedBuffer(format: outFmt, packetCapacity: 4, maximumPacketSize: max(c.maximumOutputPacketSize, 1536))
            var fed = false
            var err: NSError?
            _ = c.convert(to: outBuf, error: &err) { _, status in
                if fed { status.pointee = .noDataNow; return nil }
                fed = true; status.pointee = .haveData; return pcm
            }
            if let descs = outBuf.packetDescriptions {
                for i in 0..<Int(outBuf.packetCount) {
                    let d = descs[i]
                    frames.append(Data(bytes: outBuf.data.advanced(by: Int(d.mStartOffset)), count: Int(d.mDataByteSize)))
                }
            }
        }
        if Date().timeIntervalSince(lastSend) > 0.5 && !frames.isEmpty {
            var p = Data([2])
            let r = UInt32(rate)
            p.append(contentsOf: [UInt8(r >> 24), UInt8((r >> 16) & 0xFF), UInt8((r >> 8) & 0xFF), UInt8(r & 0xFF), 2, UInt8(config.count)])
            p.append(config)
            p.append(contentsOf: [UInt8(frames.count >> 8), UInt8(frames.count & 0xFF)])
            for f in frames { p.append(contentsOf: [UInt8(f.count >> 8), UInt8(f.count & 0xFF)]); p.append(f) }
            frames.removeAll(); lastSend = Date()
            out(p)
        }
    }
}

/// The follower: packets → AAC decoder → its own player, with a second and a half of cushion.
final class Listener {
    private let q = DispatchQueue(label: "jam-listen")
    private var queue: [Data] = []
    private let engine = AVAudioEngine()
    private let player = AVAudioPlayerNode()
    private var converter: AVAudioConverter?
    private var aacFmt: AVAudioFormat?
    private var pcmFmt: AVAudioFormat?
    private var key = ""
    private var playing = false
    private var scheduled = 0
    private var stopped = false

    func offer(_ p: Data) {
        q.async {
            guard !self.stopped else { return }
            self.queue.append(p)
            while self.queue.count > 20 { self.queue.removeFirst() }   // over ten seconds behind: catch up
            if !self.playing && self.queue.count < 3 { return }        // a cushion before playing
            while !self.queue.isEmpty { self.play(self.queue.removeFirst()) }
        }
    }
    func finish() { q.async { self.stopped = true; self.player.stop(); self.engine.stop() } }

    private func setup(rate: Double, ch: Int, config: Data) {
        player.stop(); engine.stop()
        var asbd = AudioStreamBasicDescription(mSampleRate: rate, mFormatID: kAudioFormatMPEG4AAC, mFormatFlags: 2, mBytesPerPacket: 0,
                                               mFramesPerPacket: 1024, mBytesPerFrame: 0, mChannelsPerFrame: UInt32(ch), mBitsPerChannel: 0, mReserved: 0)
        guard let a = AVAudioFormat(streamDescription: &asbd) else { return }
        a.magicCookie = config   // the AudioSpecificConfig
        guard let p = AVAudioFormat(commonFormat: .pcmFormatFloat32, sampleRate: rate, channels: AVAudioChannelCount(ch), interleaved: false),
              let c = AVAudioConverter(from: a, to: p) else { return }
        aacFmt = a; pcmFmt = p; converter = c
        if engine.attachedNodes.contains(player) == false { engine.attach(player) }
        engine.connect(player, to: engine.mainMixerNode, format: p)
        try? engine.start()
        player.play(); playing = false
    }

    private func play(_ d: Data) {
        let b = [UInt8](d)
        guard b.count > 8, b[0] == 2 else { return }
        var i: Int
        let rate = Double(UInt32(b[1]) << 24 | UInt32(b[2]) << 16 | UInt32(b[3]) << 8 | UInt32(b[4]))
        let ch = Int(b[5]), cl = Int(b[6]); i = 7
        guard i + cl + 2 <= b.count else { return }
        let config = Data(b[i..<(i + cl)]); i += cl
        let k = "\(rate)/\(ch)/" + config.map { String($0) }.joined(separator: ",")
        if k != key { setup(rate: rate, ch: max(1, ch), config: config); key = k }
        guard let c = converter, let a = aacFmt, let p = pcmFmt else { return }
        let n = Int(b[i]) << 8 | Int(b[i + 1]); i += 2
        for _ in 0..<n {
            guard i + 2 <= b.count else { return }
            let len = Int(b[i]) << 8 | Int(b[i + 1]); i += 2
            guard i + len <= b.count, len > 0 else { return }
            let comp = AVAudioCompressedBuffer(format: a, packetCapacity: 1, maximumPacketSize: len)
            b.withUnsafeBufferPointer { src in comp.data.copyMemory(from: src.baseAddress! + i, byteCount: len) }
            comp.packetDescriptions?[0] = AudioStreamPacketDescription(mStartOffset: 0, mVariableFramesInPacket: 0, mDataByteSize: UInt32(len))
            comp.packetCount = 1; comp.byteLength = UInt32(len)
            i += len
            guard let pcm = AVAudioPCMBuffer(pcmFormat: p, frameCapacity: 2048) else { continue }
            var fed = false
            var err: NSError?
            _ = c.convert(to: pcm, error: &err) { _, status in
                if fed { status.pointee = .noDataNow; return nil }
                fed = true; status.pointee = .haveData; return comp
            }
            if pcm.frameLength > 0 {
                player.scheduleBuffer(pcm, completionHandler: nil)
                if !playing { player.play(); playing = true }
            }
        }
    }
}

/// The jam panel: set the relay, start a jam or join with a code; then lead/follow and the follower's two buttons.
struct JamPanel: View {
    let close: () -> Void
    @ObservedObject private var j = Jam.shared
    @State private var joining = false
    @State private var joinCode = ""
    @State private var editingRelay = false
    @State private var sharing = false

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("JAM OVER THE INTERNET").font(Look.head(10)).foregroundColor(Look.ink)
                Spacer()
                Key(title: "✕", color: Look.red) { close() }
            }
            switch j.state {
            case .idle:
                small("One phone leads and its mix goes out like a private radio broadcast (a few seconds behind). The other listens, and can send \"Hey, wait!\" or \"My turn!\", which the leader's phone says aloud. Works between iPhone and Android.")
                small(j.relay.isEmpty ? "Relay: not set yet (see relay/README.md)" : "Relay: " + j.relay.replacingOccurrences(of: "https://", with: ""))
                HStack(spacing: 6) {
                    Key(title: j.relay.isEmpty ? "SET RELAY" : "CHANGE RELAY", color: Look.yellow) { editingRelay = true }
                    Key(title: "START A JAM", color: Look.green) { j.start() }
                    Key(title: "JOIN WITH A CODE", color: Look.purple) { joining = true }
                }
                if !j.status.isEmpty { small(j.status) }
            case .creating, .connecting:
                small(j.status)
            case .waiting:
                let c = j.code ?? ""
                Text(String(c.prefix(4)) + "-" + String(c.dropFirst(4))).font(Look.head(24)).foregroundColor(Look.ink)
                small(j.status + " Waiting for your partner…")
                HStack(spacing: 6) {
                    Key(title: "SHARE CODE", color: Look.green) { sharing = true }
                    Key(title: "CANCEL", color: Look.red) { j.leave() }
                }
            case .connected:
                let lead = j.role == .lead
                Text(lead ? "You're leading: your partner hears your mix, a few seconds behind." : "You're following: listening to your partner. Play along; they won't hear you.")
                    .font(Look.body(14)).foregroundColor(Look.ink).fixedSize(horizontal: false, vertical: true)
                HStack(spacing: 6) {
                    Key(title: "LEAD", color: Look.green, on: j.myWant == .lead) { j.want(.lead) }
                    Key(title: "FOLLOW", color: Look.yellow, on: j.myWant == .follow) { j.want(.follow) }
                }
                if j.myWant != j.role { small("Waiting for your partner to switch too…") }
                else if j.partnerWant != (lead ? .follow : .lead) { small(j.partnerWant == .lead ? "Your partner wants to lead: tap Follow to hand it over." : "Your partner wants you to lead: tap Lead to take over.") }
                if !lead {
                    HStack(spacing: 6) {
                        Key(title: "HEY, WAIT!", color: Look.yellow) { j.sayToLeader(turn: false) }
                        Key(title: "MY TURN!", color: Look.green) { j.sayToLeader(turn: true) }
                    }
                }
                Key(title: "LEAVE THE JAM", color: Look.red) { j.leave() }
            }
        }
        .padding(10).frame(width: 360).plate()
        .alert("Your partner's jam code", isPresented: $joining) {
            TextField("ABCD-1234", text: $joinCode).textInputAutocapitalization(.characters)
            Button("Join") { j.join(joinCode); joinCode = "" }
            Button("Cancel", role: .cancel) {}
        }
        .alert("Relay address", isPresented: $editingRelay) {
            TextField("https://…workers.dev", text: $j.relay).textInputAutocapitalization(.never).keyboardType(.URL)
            Button("Done") {}
        }
        .sheet(isPresented: $sharing) {
            let c = j.code ?? ""
            ShareSheet(items: ["Jam with me in 5 Eye Yeti: open the jam panel and join with code \(c.prefix(4))-\(c.dropFirst(4)) (works once, for 10 minutes)."])
        }
    }
    private func small(_ t: String) -> some View {
        Text(t).font(Look.body(12)).foregroundColor(Look.deep).fixedSize(horizontal: false, vertical: true)
    }
}
