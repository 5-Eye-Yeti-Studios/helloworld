import SwiftUI
import Shared

// The studio's newer parts on the iPhone, all on the shared session (the same logic as Android):
// the clip bar (Jam loops and Clips), the Clip Launcher, the Flowers page and the mixer.

/// Under the studio: Jam or Clips, the loop length, ● to record the block in front, and its clips
/// (tap to play or stop; hold for more).
struct ClipBar: View {
    /** ➜ Launcher: opens the Clip Launcher. */
    var launcher: () -> Void = {}
    @ObservedObject var m = StudioModel.shared
    private var s: Session { m.s }
    @State private var renaming: String?
    @State private var newName = ""
    var body: some View {
        let block = s.page
        let _ = m.tick
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 4) {
                Key(title: s.modeIsJam ? "Jam" : "Clips", color: Pal.aqua, on: s.modeIsJam, minWidth: 64) { s.setJam(on: !s.modeIsJam) }
                Stepper5(label: "Clip length", value: "\(s.barsFor(id: block)) bar" + (s.barsFor(id: block) > 1 ? "s" : "")) { d in s.setBarsFor(id: block, bars: s.barsFor(id: block) + Int32(d)) }.frame(width: 110)
                Key(title: s.recording ? (s.recArmed ? "● Count-in…" : "■ Stop") : "● Record clip", color: Look.red, on: s.recording, minWidth: 56) { s.recordMidi() }
                if s.modeIsJam {
                    ForEach(s.jamLoopIds(), id: \.self) { id in item(id) }
                    if !s.jamLoopIds().isEmpty { Key(title: "CLEAR JAM", color: Look.red) { s.clearJam() } }
                } else {
                    ForEach(s.clipIdsFor(id: block), id: \.self) { id in item(id) }
                    if s.clipIdsFor(id: block).isEmpty { Text("No clips yet: ● Record clip").font(Look.body(14)).foregroundColor(Pal.brownD).padding(.horizontal, 10).frame(minHeight: 38).pixelBox(Pal.paper) }
                }
                Key(title: "➜ Launcher", color: Look.yellow) { launcher() }
            }
        }
        .alert("Rename", isPresented: Binding(get: { renaming != nil }, set: { if !$0 { renaming = nil } })) {
            TextField("Name", text: $newName)
            Button("OK") { if let r = renaming { s.rename(id: r, n: newName) }; renaming = nil }
            Button("Cancel", role: .cancel) { renaming = nil }
        }
    }
    private func item(_ id: String) -> some View {
        let playing = s.isPlaying(id: id)
        let title = s.nameOf(id: id) + (s.inLauncher(id: id) ? " ➜" : "")
        return Text(title).font(Look.body(13)).foregroundColor(playing ? Pal.cream : Pal.brownD).lineLimit(1)
            .padding(.horizontal, 10).frame(minHeight: 38)
            .pixelBox(playing ? Pal.accent(s.page) : (s.isSelected(id: id) ? Pal.paper : Pal.cream))
            .onTapGesture { s.toggleClip(id: id); s.selectClipId(id: id) }
            .contextMenu {
                if s.isJam(id: id) { Button("Keep it (into the Clip Launcher)") { s.keepLoop(id: id) } }
                else { Button(s.inLauncher(id: id) ? "Take it out of the Clip Launcher" : "Send to the Clip Launcher") { s.toggleInLauncher(id: id) } }
                Menu("Length") { ForEach([1, 2, 4, 8, 16], id: \.self) { b in Button("\(b) bar\(b == 1 ? "" : "s")") { s.setClipBars(id: id, bars: Int32(b)) } } }
                Button("Rename…") { newName = s.nameOf(id: id); renaming = id }
                Button("Delete", role: .destructive) { s.deleteClip(id: id) }
            }
    }
}

/// The Clip Launcher: a column per block and track; tap to queue, ▶ plays the queued scene (now, or
/// when the loop comes round). Planted flowers sit along the top: tap one, then the clips it colours (a
/// daisy chain). Hold anything for its volume, pan, mute, name, or to lay it to rest.
struct LauncherView: View {
    @ObservedObject var m = StudioModel.shared
    private var s: Session { m.s }
    let close: () -> Void
    @State private var chaining: String?
    @State private var picked: [String] = []
    @State private var editing: String?

    var body: some View {
        let _ = m.tick
        ZStack {
            Tv.wood.ignoresSafeArea()
            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 6) {
                    Key(title: "◀\u{FE0E} STUDIO", color: Look.purple) { close() }
                    Key(title: s.sceneQueued ? "▶ QUEUED" : "▶\u{FE0E} PLAY SCENE", color: Look.green, on: s.sceneQueued) { s.playScene() }
                    Key(title: "■\u{FE0E}", color: Look.red) { s.stopScene() }
                    TimelineView(.periodic(from: .now, by: 0.1)) { _ in Text(s.position()).font(Look.body(14)).foregroundColor(Look.ink).frame(width: 70, height: 38).plate(Look.faceD) }
                    Spacer()
                    if let c = chaining {
                        Text("Tap clips for \(s.nameOf(id: c)), then DONE").font(Look.body(13)).foregroundColor(Look.yellow)
                        Key(title: "DONE", color: Look.green, on: true) { s.makeChain(flowerId: c, ids: picked); chaining = nil }
                    }
                }
                // planted flowers
                HStack(spacing: 4) {
                    ForEach(s.launcherFlowers.map { $0.id }, id: \.self) { fid in
                        Key(title: "✿ " + s.nameOf(id: fid) + (s.chainIndex(flowerId: fid) >= 0 ? " ⛓" : ""), color: Look.accent(Int(s.chainIndex(flowerId: fid)) + 1), on: chaining == fid) {
                            if chaining == fid { chaining = nil } else { chaining = fid; picked = s.chainOf(flowerId: fid) }
                        }
                        .contextMenu {
                            Button("Undo its chain") { s.makeChain(flowerId: fid, ids: []) }
                            Button("Back to the Flowers page") { s.bury(id: fid) }
                        }
                    }
                    if s.launcherFlowers.isEmpty { Text("Plant flowers from the Flowers page to colour clips here.").font(Look.body(12)).foregroundColor(Pal.cream) }
                }
                ScrollView(.horizontal) {
                    HStack(alignment: .top, spacing: 8) {
                        ForEach(lanes, id: \.self) { lane in
                            VStack(spacing: 4) {
                                Text(laneTitle(lane)).font(Look.head(9)).foregroundColor(Pal.cream).frame(width: 130, height: 22).background(Color.black.opacity(0.35))
                                ForEach(items(lane), id: \.self) { id in cell(id) }
                            }
                        }
                    }
                }
                if let e = editing { editor(e) }
            }
            .padding(10)
        }
        .onAppear { s.enterLauncher() }
    }

    private var lanes: [String] { s.blockIds() + ["track0", "track1", "track2"] }
    private func laneTitle(_ l: String) -> String { l.hasPrefix("track") ? Session.companion.CHANNEL_NAMES[Int(String(l.last!))!] + " track" : s.engineTitle(id: l) }
    private func items(_ lane: String) -> [String] { s.launcherIds().filter { s.laneOf(id: $0) == lane } }

    private func cell(_ id: String) -> some View {
        let playing = s.isPlaying(id: id), queued = s.isQueued(id: id), inChain = picked.contains(id)
        return VStack(alignment: .leading, spacing: 2) {
            Text(s.nameOf(id: id)).font(Look.body(13)).foregroundColor(playing ? .white : Look.ink).lineLimit(1)
            Text((queued ? "QUEUED" : " ") + (s.mutedOf(id: id) ? " · MUTED" : "")).font(Look.body(10)).foregroundColor(playing ? .white : Look.deep)
        }
        .padding(8).frame(width: 130, height: 54, alignment: .leading)
        .plate(playing ? Look.green : (queued ? Look.yellow : Look.face))
        .overlay(Rectangle().stroke(chaining != nil && inChain ? Look.purple : .clear, lineWidth: 4))
        .onTapGesture {
            if chaining != nil { if let i = picked.firstIndex(of: id) { picked.remove(at: i) } else { picked.append(id) } }
            else { s.toggleQueued(id: id) }
        }
        .onLongPressGesture { editing = id }
    }

    /// One item's volume, pan and mute, its name, and laying it to rest.
    private func editor(_ id: String) -> some View {
        HStack(spacing: 8) {
            Text(s.nameOf(id: id)).font(Look.body(14)).foregroundColor(Look.ink).frame(width: 120, alignment: .leading)
            VStack(alignment: .leading, spacing: 0) {
                Text("Volume").font(Look.body(10)).foregroundColor(Look.deep)
                Slider(value: Binding(get: { s.volumeOf(id: id) }, set: { s.setVolume(id: id, v: $0) }), in: 0...1).tint(Look.green)
            }
            VStack(alignment: .leading, spacing: 0) {
                Text("Pan").font(Look.body(10)).foregroundColor(Look.deep)
                Slider(value: Binding(get: { s.panOf(id: id) }, set: { s.setPan(id: id, v: $0) }), in: -1...1).tint(Look.purple)
            }
            Key(title: s.mutedOf(id: id) ? "UNMUTE" : "MUTE", color: Look.yellow, on: s.mutedOf(id: id)) { s.toggleMute(id: id) }
            Key(title: "▶/■", color: Look.green) { s.toggleClip(id: id) }
            Key(title: "LAY TO REST", color: Look.red) { s.bury(id: id); editing = nil }
            Key(title: "✕", color: Look.purple) { editing = nil }
        }
        .padding(8).plate(Look.faceD)
    }
}

/// The Flowers page: your effect flowers. Pick one to shape it (every setting), hear it on everything
/// (AUDITION), set how far it's bloomed, and plant it in the Clip Launcher.
struct FlowersView: View {
    @ObservedObject var m = StudioModel.shared
    private var s: Session { m.s }
    let close: () -> Void
    @State private var shaping = false
    var body: some View {
        let _ = m.tick
        let fid = s.flowerId
        ZStack {
            Tv.wood.ignoresSafeArea()
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 6) {
                    Key(title: "◀\u{FE0E} STUDIO", color: Look.purple) { s.setAudition(on: false); close() }
                    Text("FLOWERS").font(Look.head(12)).foregroundColor(Pal.cream)
                    Spacer()
                    Key(title: "+ NEW FLOWER", color: Look.green) { _ = s.addFlower() }
                }
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 4) {
                        ForEach(s.flowerIds(), id: \.self) { id in
                            Key(title: "✿ " + s.nameOf(id: id) + (s.isPlanted(id: id) ? " (planted)" : ""), color: Look.accent(2), on: id == fid) { s.selectFlower(id: id) }
                                .contextMenu {
                                    Button("Duplicate") { s.duplicateFlower(id: id) }
                                    Button("Delete", role: .destructive) { s.deleteFlower(id: id) }
                                }
                        }
                    }
                }
                if !fid.isEmpty {
                    HStack(spacing: 8) {
                        Key(title: s.auditioning ? "AUDITION ON" : "AUDITION", color: Look.yellow, on: s.auditioning) { s.setAudition(on: !s.auditioning) }
                        Key(title: s.isPlanted(id: fid) ? "PLANTED" : "PLANT IN THE LAUNCHER", color: Look.green, on: s.isPlanted(id: fid)) { s.plantFlower(id: fid) }
                        Key(title: "SHAPE IT…", color: Look.purple) { shaping = true }
                    }
                    VStack(alignment: .leading, spacing: 0) {
                        Text("Bloom: how much of it is heard (the Clip Launcher's daisy chains use it)").font(Look.body(12)).foregroundColor(Look.hi)
                        Slider(value: Binding(get: { s.bloomOf(id: fid) }, set: { s.setBloom(id: fid, b: $0); m.refresh() }), in: 0...1).tint(Look.green)
                    }
                    .padding(8).plate(Look.faceD)
                    Text("A flower is a whole effects chain: pitch, resonator, chorus and flanger, phaser, ring mod, decimator, tremolo, auto-pan, delay, reverb with shimmer, stutter and gate, with LFOs to move them. Hold a flower to duplicate or delete it.")
                        .font(Look.body(13)).foregroundColor(Pal.cream)
                }
                Spacer()
            }
            .padding(12)
        }
        .fullScreenCover(isPresented: $shaping) { SoundDrawer(block: "flower:" + fid, title: "✿ " + s.nameOf(id: fid)) { shaping = false; s.save() } }
    }
}

/// The mixer: every block's level, mute and inserts (filter, compressors with sidechain, Wraith, flower
/// effects); the three audio tracks (arm, monitor, input, level, inserts and strip, ● to record a take);
/// the master level and strip; and recording the whole song.
struct MixerView: View {
    @ObservedObject var m = StudioModel.shared
    private var s: Session { m.s }
    let close: () -> Void
    @State private var editing: (String, String)?
    @State private var amp: Int?
    var body: some View {
        let _ = m.tick
        ZStack {
            Tv.wood.ignoresSafeArea()
            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 6) {
                    Key(title: "◀\u{FE0E} STUDIO", color: Look.purple) { close() }
                    Text("MIXER").font(Look.head(12)).foregroundColor(Pal.cream)
                    Key(title: s.audioRecording ? (s.audioCountingIn ? "● COUNT-IN" : "● RECORDING") : "● RECORD TRACKS", color: Look.red, on: s.audioRecording) {
                        if s.audioRecording { s.recordAudio() } else { MicIn.shared.ensure { ok in if ok { s.recordAudio() } } }
                    }
                    Key(title: s.masterArmed ? (s.taping ? "SONG ● REC" : "SONG ARMED") : "RECORD SONG", color: Look.yellow, on: s.masterArmed) { s.toggleMasterArm() }
                    Spacer()
                }
                ScrollView(.horizontal) {
                    HStack(alignment: .top, spacing: 6) {
                        ForEach(s.blockIds(), id: \.self) { id in blockStrip(id) }
                        ForEach(0..<3, id: \.self) { ch in trackStrip(ch) }
                        masterStrip
                    }
                }
            }
            .padding(10)
        }
        .fullScreenCover(isPresented: Binding(get: { editing != nil }, set: { if !$0 { editing = nil } })) {
            if let e = editing { SoundDrawer(block: e.0, title: e.1) { editing = nil; s.save() } }
        }
        .sheet(isPresented: Binding(get: { amp != nil }, set: { if !$0 { amp = nil } })) {
            if let ch = amp { AmpSheet(ch: ch, title: Session.companion.CHANNEL_NAMES[ch] + " track · amp") }
        }
    }

    private func fader(_ v: Float, _ set: @escaping (Float) -> Void) -> some View {
        Slider(value: Binding(get: { v }, set: { set($0); m.refresh() }), in: 0...1).tint(Look.green)
    }
    private func blockStrip(_ id: String) -> some View {
        VStack(spacing: 4) {
            Text(s.engineTitle(id: id)).font(Look.head(9)).foregroundColor(Look.ink).frame(height: 20)
            fader(IosStudio.shared.paramNorm(id: id, pid: "volume")) { IosStudio.shared.setParamNorm(id: id, pid: "volume", n: $0) }
            Key(title: s.laneMuted(laneId: id) ? "MUTED" : "MUTE", color: Look.yellow, on: s.laneMuted(laneId: id)) { s.toggleLaneMute(laneId: id) }
            fxKeys(id, s.engineTitle(id: id))
        }
        .padding(8).frame(width: 150).plate(Look.faceD)
    }
    private func trackStrip(_ ch: Int) -> some View {
        let name = Session.companion.CHANNEL_NAMES[ch], lane = "track\(ch)", c = Int32(ch)
        return VStack(spacing: 4) {
            Text(name.uppercased() + " TRACK").font(Look.head(9)).foregroundColor(Look.ink).frame(height: 20)
            Text("\(s.takeIdsOn(ch: c).count) takes · \(Int(s.secondsOn(ch: c)))s").font(Look.body(11)).foregroundColor(Look.deep)
            fader(s.trackLevel(ch: c)) { s.setTrackLevel(ch: c, v: $0) }
            HStack(spacing: 3) {
                Key(title: "ARM", color: Look.red, on: s.isArmed(ch: c), minWidth: 40) { s.toggleArm(ch: c) }
                Key(title: "MON", color: Look.green, on: s.isMonitored(ch: c), minWidth: 40) { MicIn.shared.ensure { ok in if ok { s.toggleMonitor(ch: c) } } }
            }
            Stepper5(label: "Input", value: ["1", "2", "1+2"][Int(s.trackInput(ch: c))]) { d in s.setTrackInput(ch: c, i: (s.trackInput(ch: c) + Int32(d) + 3) % 3) }
            Key(title: s.laneMuted(laneId: lane) ? "MUTED" : "MUTE", color: Look.yellow, on: s.laneMuted(laneId: lane)) { s.toggleLaneMute(laneId: lane) }
            fxKeys(lane, name + " track")
            Key(title: "STRIP", color: Look.purple) { editing = ("strip:\(ch)", name + " track · strip") }
            Key(title: IosAmps.shared.isOn(ch: c) ? "AMP ●" : "AMP", color: Look.red, on: IosAmps.shared.isOn(ch: c)) { amp = ch }
        }
        .padding(8).frame(width: 150).plate(Look.faceD)
    }
    private var masterStrip: some View {
        VStack(spacing: 4) {
            Text("MASTER").font(Look.head(9)).foregroundColor(Look.ink).frame(height: 20)
            fader(s.audioMaster) { s.setMasterLevel(v: $0) }
            Key(title: s.metronome ? "CLICK ON" : "CLICK", color: Look.yellow, on: s.metronome) { s.setMetronome(on: !s.metronome) }
            Key(title: "MASTER STRIP", color: Look.purple) { editing = ("master", "Master · strip") }
        }
        .padding(8).frame(width: 150).plate(Look.faceD)
    }
    private func fxKeys(_ lane: String, _ title: String) -> some View {
        VStack(spacing: 3) {
            Key(title: IosStudio.shared.laneActive(id: lane) ? "INSERTS ●" : "INSERTS", color: Look.purple, on: IosStudio.shared.laneActive(id: lane)) { editing = ("lane:" + lane, title + " · inserts") }
            Key(title: "WRAITH", color: Look.purple) { editing = ("wraith:" + lane, title + " · Wraith") }
            Key(title: "FLOWER FX", color: Look.purple) { editing = ("laneflower:" + lane, title + " · flower effects") }
        }
    }
}

/// A message from the studio, for a moment, at the bottom.
struct Toast: View {
    @ObservedObject var m = StudioModel.shared
    var body: some View {
        if let t = m.message {
            Text(t).font(Look.body(14)).foregroundColor(Look.ink).padding(10).plate(Look.hi).padding(.bottom, 8)
                .transition(.opacity)
        }
    }
}
