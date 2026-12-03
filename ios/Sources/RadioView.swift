import SwiftUI
import AVFoundation
import MediaToolbox
import Shared

/// Internet radio. A station plays through its own player alongside the app's sound, so it keeps
/// going while you play along. While recording, the decoded sound is copied off (up to a minute)
/// for the samplers. Stations come from the community Radio Browser directory, or a stream URL.
final class Radio: NSObject, ObservableObject {
    static let shared = Radio()
    struct Station: Codable, Hashable { var name: String; var url: String }
    struct Found: Identifiable { let name: String; let url: String; let info: String; var id: String { url + name } }

    @Published var stations: [Station]
    @Published private(set) var current = -1
    @Published private(set) var playing = false
    @Published private(set) var buffering = false
    @Published private(set) var recording = false
    @Published private(set) var nowTitle: String?
    @Published private(set) var error: String?
    @Published private(set) var recSeconds: Float = 0
    @Published var volume: Float = UserDefaults.standard.object(forKey: "radioVol") as? Float ?? 0.8 {
        didSet { player?.volume = volume; UserDefaults.standard.set(volume, forKey: "radioVol") }
    }
    static let maxSeconds = 60
    private var player: AVPlayer?
    private var observers: [NSKeyValueObservation] = []
    private var meta: AVPlayerItemMetadataOutput?

    // the recording, filled from the audio tap
    fileprivate let lock = NSLock()
    fileprivate var buf: [Float] = []
    fileprivate var rate: Double = 44_100
    fileprivate var chans = 2
    fileprivate var interleaved = false
    fileprivate var taking = false

    private static let defaults = [
        Station(name: "SomaFM Groove Salad", url: "https://ice2.somafm.com/groovesalad-128-mp3"),
        Station(name: "SomaFM Drone Zone", url: "https://ice2.somafm.com/dronezone-128-mp3"),
        Station(name: "SomaFM Secret Agent", url: "https://ice2.somafm.com/secretagent-128-mp3"),
        Station(name: "SomaFM Lush", url: "https://ice2.somafm.com/lush-128-mp3"),
    ]

    override init() {
        if let d = UserDefaults.standard.data(forKey: "radioStations"), let s = try? JSONDecoder().decode([Station].self, from: d), !s.isEmpty { stations = s }
        else { stations = Radio.defaults }
        super.init()
    }
    private func save() { if let d = try? JSONEncoder().encode(stations) { UserDefaults.standard.set(d, forKey: "radioStations") } }

    func play(_ i: Int) {
        guard stations.indices.contains(i), let url = URL(string: stations[i].url) else { return }
        stop()
        current = i; error = nil; nowTitle = nil; buffering = true; playing = true
        let item = AVPlayerItem(url: url)
        let out = AVPlayerItemMetadataOutput(identifiers: nil)
        out.setDelegate(self, queue: .main); item.add(out); meta = out
        let p = AVPlayer(playerItem: item); p.volume = volume; player = p
        observers = [
            item.observe(\.status) { [weak self] it, _ in DispatchQueue.main.async {
                guard let self else { return }
                if it.status == .failed { self.error = "Couldn't play that station"; self.playing = false; self.buffering = false }
                if it.status == .readyToPlay { self.attachTap(it) }
            } },
            p.observe(\.timeControlStatus) { [weak self] pl, _ in DispatchQueue.main.async { self?.buffering = pl.timeControlStatus == .waitingToPlayAtSpecifiedRate } },
        ]
        p.play()
    }
    func toggle() { if playing { stop() } else { play(max(0, current)) } }
    func stop() {
        if recording { _ = stopRecording() }
        player?.pause(); player = nil; observers = []; meta = nil
        playing = false; buffering = false
    }
    func tune(_ d: Int) { guard !stations.isEmpty else { return }; let n = stations.count; play((((current < 0 ? 0 : current) + d) % n + n) % n) }
    func add(_ s: Station) { stations.append(s); save(); play(stations.count - 1) }
    func remove(_ i: Int) {
        guard stations.indices.contains(i) else { return }
        if i == current { stop(); current = -1 } else if i < current { current -= 1 }
        stations.remove(at: i); save()
    }

    // ---- recording off the air
    private func attachTap(_ item: AVPlayerItem) {
        guard let track = item.tracks.first(where: { $0.assetTrack?.mediaType == .audio })?.assetTrack else { return }
        var cb = MTAudioProcessingTapCallbacks(
            version: kMTAudioProcessingTapCallbacksVersion_0, clientInfo: nil,
            init: { _, _, storage in storage.pointee = nil }, finalize: nil,
            prepare: { _, _, fmt in
                let r = Radio.shared, f = fmt.pointee
                r.lock.lock(); r.rate = f.mSampleRate; r.chans = max(1, Int(f.mChannelsPerFrame))
                r.interleaved = f.mFormatFlags & kAudioFormatFlagIsNonInterleaved == 0; r.lock.unlock()
            }, unprepare: nil,
            process: { tap, frames, _, list, framesOut, flagsOut in
                guard MTAudioProcessingTapGetSourceAudio(tap, frames, list, flagsOut, nil, framesOut) == noErr else { return }
                let r = Radio.shared
                r.lock.lock(); defer { r.lock.unlock() }
                guard r.taking, r.buf.count < Int(r.rate) * Radio.maxSeconds else { return }
                let n = Int(framesOut.pointee)
                let abl = UnsafeMutableAudioBufferListPointer(list)
                if r.interleaved, let d = abl.first?.mData?.assumingMemoryBound(to: Float.self) {
                    let c = r.chans
                    for i in 0..<n { var s: Float = 0; for k in 0..<c { s += d[i * c + k] }; r.buf.append(s / Float(c)) }
                } else {
                    let chs = abl.compactMap { $0.mData?.assumingMemoryBound(to: Float.self) }
                    guard !chs.isEmpty else { return }
                    for i in 0..<n { var s: Float = 0; for c in chs { s += c[i] }; r.buf.append(s / Float(chs.count)) }
                }
            })
        var tapRef: Unmanaged<MTAudioProcessingTap>?
        guard MTAudioProcessingTapCreate(kCFAllocatorDefault, &cb, kMTAudioProcessingTapCreationFlag_PreEffects, &tapRef) == noErr, let tapRef else { return }
        let params = AVMutableAudioMixInputParameters(track: track)
        params.audioTapProcessor = tapRef.takeRetainedValue()
        let mix = AVMutableAudioMix(); mix.inputParameters = [params]
        item.audioMix = mix
    }
    private var recTimer: Timer?
    func startRecording() {
        guard playing else { return }
        lock.lock(); buf = []; buf.reserveCapacity(48_000 * 8); taking = true; lock.unlock()
        recording = true; recSeconds = 0
        recTimer = Timer.scheduledTimer(withTimeInterval: 0.25, repeats: true) { [weak self] _ in
            guard let self else { return }
            self.lock.lock(); let s = Float(self.buf.count) / Float(self.rate); self.lock.unlock()
            self.recSeconds = s
            if s >= Float(Radio.maxSeconds) - 0.05 { self.recTimer?.invalidate() }
        }
    }
    /// The sound recorded, mono at the app's rate.
    func stopRecording() -> [Float] {
        recTimer?.invalidate(); recTimer = nil
        lock.lock(); taking = false; let d = buf, r = rate; buf = []; lock.unlock()
        recording = false
        let k = r / Double(IosSession.shared.sampleRate)
        guard abs(k - 1) > 0.001, d.count > 1 else { return d }
        let m = Int(Double(d.count) / k), n = d.count
        return (0..<m).map { i in let p = Double(i) * k; let j = Int(p); let fr = Float(p - Double(j)); let a = d[min(j, n - 1)], b = d[min(j + 1, n - 1)]; return a + (b - a) * fr }
    }

    // ---- finding stations
    static func search(_ q: String) async -> [Found] {
        var c = URLComponents(string: "https://all.api.radio-browser.info/json/stations/search")!
        c.queryItems = [.init(name: "limit", value: "40"), .init(name: "hidebroken", value: "true"), .init(name: "order", value: "clickcount"),
                        .init(name: "reverse", value: "true"), .init(name: "name", value: q)]
        var req = URLRequest(url: c.url!, timeoutInterval: 10)
        req.setValue("5IY-Radio/1.0", forHTTPHeaderField: "User-Agent")
        guard let (data, _) = try? await URLSession.shared.data(for: req),
              let arr = (try? JSONSerialization.jsonObject(with: data)) as? [[String: Any]] else { return [] }
        return arr.compactMap { o in
            let u = (o["url_resolved"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? (o["url"] as? String ?? "")
            guard !u.isEmpty else { return nil }
            let name = (o["name"] as? String ?? "").trimmingCharacters(in: .whitespaces)
            let br = o["bitrate"] as? Int ?? 0
            let info = [o["countrycode"] as? String ?? "", o["codec"] as? String ?? "", br > 0 ? "\(br)k" : ""].filter { !$0.isEmpty }.joined(separator: " · ")
            return Found(name: name.isEmpty ? "Station" : name, url: u, info: info)
        }
    }
}

extension Radio: AVPlayerItemMetadataOutputPushDelegate {
    func metadataOutput(_ output: AVPlayerItemMetadataOutput, didOutputTimedMetadataGroups groups: [AVTimedMetadataGroup], from track: AVPlayerItemTrack?) {
        let t = groups.flatMap { $0.items }.first(where: { $0.commonKey == .commonKeyTitle || ($0.identifier?.rawValue.contains("StreamTitle") ?? false) })
        nowTitle = (t?.value as? String).flatMap { $0.trimmingCharacters(in: .whitespaces).isEmpty ? nil : $0 }
    }
}

/// The radio: a 1980s portable — a tuning dial with the station window, piano keys along the top
/// (◀ TUNE ▶, PLAY/STOP, REC), a volume wheel, and the station list with search.
struct RadioPanel: View {
    let close: () -> Void
    @ObservedObject private var r = Radio.shared
    @State private var query = ""
    @State private var found: [Radio.Found] = []
    @State private var searching = false
    @State private var adding = false
    @State private var newName = ""
    @State private var newUrl = ""
    @State private var take: [Float]?
    @State private var offset = CGSize.zero
    @State private var dragStart = CGSize.zero
    private static let chrome = Color(red: 0.80, green: 0.80, blue: 0.78)
    private static let shell = Color(red: 0.20, green: 0.19, blue: 0.22)
    private static let amber = Color(red: 1.0, green: 0.70, blue: 0.25)

    var body: some View {
        VStack(spacing: 8) {
            // piano keys along the top
            HStack(spacing: 3) {
                pianoKey("◀") { r.tune(-1) }
                pianoKey(r.playing ? "STOP" : "PLAY", lit: r.playing) { r.toggle() }
                pianoKey("REC", lit: r.recording, red: true) {
                    if r.recording { let d = r.stopRecording(); if d.count > 2000 { take = d } else { StudioModel.shared.say("Nothing was recorded (some stations can't be)") } }
                    else if r.playing { r.startRecording() } else { StudioModel.shared.say("Play a station first") }
                }
                pianoKey("▶") { r.tune(1) }
                pianoKey("✕") { close() }
            }
            // the station window
            VStack(alignment: .leading, spacing: 3) {
                Text(r.current >= 0 && r.current < r.stations.count ? r.stations[r.current].name : "— no station —")
                    .font(Look.head(10)).foregroundColor(RadioPanel.amber).lineLimit(1)
                Text(r.error ?? (r.recording ? String(format: "● REC %.0f s of %d", r.recSeconds, Radio.maxSeconds) : r.buffering ? "tuning in…" : (r.nowTitle ?? (r.playing ? "on the air" : "off"))))
                    .font(Look.body(13)).foregroundColor(r.error != nil || r.recording ? .red : RadioPanel.amber.opacity(0.8)).lineLimit(1)
                // the dial: one tick per station, the needle on the one playing
                Canvas { ctx, size in
                    let n = max(1, r.stations.count)
                    for i in 0..<n {
                        let x = 6 + (size.width - 12) * CGFloat(i) / CGFloat(max(1, n - 1))
                        ctx.fill(Path(CGRect(x: x, y: size.height * 0.5, width: 1, height: size.height * 0.5)), with: .color(RadioPanel.amber.opacity(0.5)))
                    }
                    if r.current >= 0 {
                        let x = 6 + (size.width - 12) * CGFloat(r.current) / CGFloat(max(1, n - 1))
                        ctx.fill(Path(CGRect(x: x - 1, y: 0, width: 3, height: size.height)), with: .color(.red))
                    }
                }.frame(height: 14)
            }
            .padding(8).frame(maxWidth: .infinity, alignment: .leading)
            .background(Color.black.opacity(0.85)).clipShape(RoundedRectangle(cornerRadius: 4))
            HStack {
                Text("VOL").font(Look.head(8)).foregroundColor(RadioPanel.chrome)
                Slider(value: Binding(get: { Double(r.volume) }, set: { r.volume = Float($0) })).tint(RadioPanel.amber)
            }
            // stations and search
            HStack(spacing: 6) {
                TextField("Find a station", text: $query).textFieldStyle(.roundedBorder).font(Look.body(14))
                    .onSubmit { find() }
                Key(title: searching ? "…" : "FIND", color: Look.purple) { find() }
                Key(title: "+URL", color: Look.purple) { adding = true }
            }
            ScrollView {
                VStack(spacing: 4) {
                    if !found.isEmpty {
                        ForEach(found) { f in
                            Button { r.add(.init(name: f.name, url: f.url)); found = [] } label: {
                                HStack { Text("+ " + f.name).lineLimit(1); Spacer(); Text(f.info).font(Look.body(11)).foregroundColor(.gray) }
                            }.font(Look.body(14)).foregroundColor(RadioPanel.chrome)
                        }
                        Divider()
                    }
                    ForEach(Array(r.stations.enumerated()), id: \.offset) { i, s in
                        Button { r.play(i) } label: {
                            HStack { Text((i == r.current ? "▶ " : "   ") + s.name).lineLimit(1); Spacer() }
                        }
                        .font(Look.body(14)).foregroundColor(i == r.current ? RadioPanel.amber : RadioPanel.chrome)
                        .contextMenu { Button("Remove this station", role: .destructive) { r.remove(i) } }
                    }
                }
            }.frame(maxHeight: 170)
            Text("Hold a station to remove it. REC copies up to a minute off the air for a sampler.").font(Look.body(11)).foregroundColor(.gray)
        }
        .padding(12).frame(width: 340)
        .background(RoundedRectangle(cornerRadius: 14).fill(RadioPanel.shell))
        .overlay(RoundedRectangle(cornerRadius: 14).stroke(RadioPanel.chrome, lineWidth: 3))
        .shadow(radius: 8)
        .offset(x: offset.width, y: offset.height)
        .gesture(DragGesture().onChanged { v in offset = CGSize(width: dragStart.width + v.translation.width, height: dragStart.height + v.translation.height) }.onEnded { _ in dragStart = offset })
        .alert("Add a station", isPresented: $adding) {
            TextField("Name", text: $newName)
            TextField("Stream URL (https://…)", text: $newUrl)
            Button("Add") { if newUrl.hasPrefix("http") { r.add(.init(name: newName.isEmpty ? "My station" : newName, url: newUrl)) }; newName = ""; newUrl = "" }
            Button("Cancel", role: .cancel) {}
        }
        .confirmationDialog("Where should the recording go?", isPresented: Binding(get: { take != nil }, set: { if !$0 { take = nil } }), titleVisibility: .visible) {
            let s = StudioModel.shared.s
            let ids = s.blockIds()
            ForEach(ids.filter { $0 == "reflections" || $0 == "leaves" }, id: \.self) { id in
                Button("Load into " + s.engineTitle(id: id)) { if let d = take { SoundFile.set(d, block: id, pad: -1, name: stationName) }; take = nil }
            }
            if ids.contains("pickup") {
                ForEach(0..<16, id: \.self) { p in
                    Button("Onto Pickup pad \(p + 1)") { if let d = take { SoundFile.set(d, block: "pickup", pad: p, name: stationName) }; take = nil }
                }
            }
            Button("Throw it away", role: .cancel) { take = nil }
        }
    }
    private var stationName: String { r.current >= 0 && r.current < r.stations.count ? String(r.stations[r.current].name.prefix(16)) : "Radio" }
    private func find() {
        let q = query.trimmingCharacters(in: .whitespaces)
        guard !q.isEmpty else { return }
        searching = true
        Task { let f = await Radio.search(q); await MainActor.run { found = f; searching = false; if f.isEmpty { StudioModel.shared.say("No stations found for \(q)") } } }
    }
    private func pianoKey(_ t: String, lit: Bool = false, red: Bool = false, _ act: @escaping () -> Void) -> some View {
        Button(action: act) {
            Text(t).font(Look.head(9)).foregroundColor(lit ? (red ? .red : RadioPanel.amber) : .black)
                .frame(maxWidth: .infinity).frame(height: 34)
                .background(LinearGradient(colors: [.white, RadioPanel.chrome], startPoint: .top, endPoint: .bottom))
                .clipShape(RoundedRectangle(cornerRadius: 3))
        }.buttonStyle(.plain)
    }
}
