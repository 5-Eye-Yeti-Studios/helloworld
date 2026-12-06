import SwiftUI
import UniformTypeIdentifiers
import Shared

/// Amp captures (.nam) and cabinet impulses (.wav) for the audio tracks. The cabs that come with the
/// app are original; no captures come with it, so they're your own, kept in Documents/Amps (and
/// your own cabs in Documents/Cabs). Import takes several at once; Save a copy writes one back out.
enum AmpLibrary {
    struct Item: Identifiable, Hashable { let name: String; let url: URL; let bundled: Bool; var id: String { name } }
    private static func mine(_ dir: String) -> URL {
        let f = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent(dir, isDirectory: true)
        try? FileManager.default.createDirectory(at: f, withIntermediateDirectories: true)
        return f
    }
    private static func list(_ bundleDir: String, _ myDir: String, _ ext: String) -> [Item] {
        let fm = FileManager.default
        let b = Bundle.main.url(forResource: bundleDir, withExtension: nil).flatMap { try? fm.contentsOfDirectory(at: $0, includingPropertiesForKeys: nil) } ?? []
        let m = (try? fm.contentsOfDirectory(at: mine(myDir), includingPropertiesForKeys: nil)) ?? []
        let one: ([URL], Bool) -> [Item] = { us, bundled in
            us.filter { $0.pathExtension.lowercased() == ext }.map { Item(name: $0.deletingPathExtension().lastPathComponent, url: $0, bundled: bundled) }
                .sorted { $0.name.lowercased() < $1.name.lowercased() }
        }
        return one(b, true) + one(m, false)
    }
    static func amps() -> [Item] { list("amps", "Amps", "nam") }
    static func cabs() -> [Item] { list("cabs", "Cabs", "wav") }
    static var credits: String { IosAmps.shared.about }

    /// Load whatever each track has chosen but not loaded (when its amp is on), off the main thread.
    static func prepare(_ ch: Int) {
        let a = IosAmps.shared, c = Int32(ch)
        guard a.isOn(ch: c) else { return }
        let amp = a.ampToLoad(ch: c), cab = a.cabToLoad(ch: c)
        if amp.isEmpty && cab.isEmpty { return }
        DispatchQueue.global(qos: .userInitiated).async {
            var problem = ""
            if !amp.isEmpty {
                if let it = amps().first(where: { $0.name == amp }), let text = try? String(contentsOf: it.url) { problem = a.loadAmp(ch: c, name: amp, text: text) }
                else { problem = "The capture \"\(amp)\" isn't on this iPhone: add it with Import" }
            }
            if !cab.isEmpty {
                if let it = cabs().first(where: { $0.name == cab }), let data = try? Data(contentsOf: it.url), var d = Banks.decode(Array(data)) {
                    let p = d.withUnsafeMutableBufferPointer { a.loadCab(ch: c, name: cab, p: $0.baseAddress!, n: Int32($0.count)) }
                    if problem.isEmpty { problem = p }
                } else if problem.isEmpty { problem = "Couldn't read the cab \(cab)" }
            }
            DispatchQueue.main.async { if !problem.isEmpty { StudioModel.shared.say(problem) }; StudioModel.shared.refresh() }
        }
    }
    static func prepareAll() { for ch in 0..<3 { prepare(ch) } }

    /// Copy your own capture or impulse in (a capture is checked first). Returns its name.
    static func importFile(_ url: URL, amp: Bool) -> String? {
        let access = url.startAccessingSecurityScopedResource()
        defer { if access { url.stopAccessingSecurityScopedResource() } }
        guard let data = try? Data(contentsOf: url) else { StudioModel.shared.say("Couldn't read that file"); return nil }
        if amp {
            let why = IosAmps.shared.check(text: String(decoding: data, as: UTF8.self))
            if !why.isEmpty { StudioModel.shared.say(why); return nil }
        } else if Banks.decode(Array(data)) == nil { StudioModel.shared.say("That isn't a WAV impulse"); return nil }
        let name = url.deletingPathExtension().lastPathComponent
        let dest = mine(amp ? "Amps" : "Cabs").appendingPathComponent(ProjectStore.safe(name) + (amp ? ".nam" : ".wav"))
        try? FileManager.default.removeItem(at: dest)
        do { try data.write(to: dest) } catch { StudioModel.shared.say("Couldn't keep that file"); return nil }
        return dest.deletingPathExtension().lastPathComponent
    }
}

/// A track's amp and cab: on/off, which capture and cab, input and output level, how much cab.
struct AmpSheet: View {
    let ch: Int
    let title: String
    @Environment(\.dismiss) private var dismiss
    @ObservedObject private var m = StudioModel.shared
    @State private var importing: Bool?   // true: an amp, false: a cab
    @State private var credits = false
    @State private var exporting: AmpFile?
    private var a: IosAmps { IosAmps.shared }
    private var c: Int32 { Int32(ch) }
    private static let namType = UTType(filenameExtension: "nam") ?? .json

    var body: some View {
        let _ = m.tick
        NavigationStack {
            List {
                Section {
                    Toggle("Amp on this track", isOn: Binding(get: { a.isOn(ch: c) }, set: { a.setOn(ch: c, on: $0); AmpLibrary.prepare(ch); m.refresh() }))
                    knob("ampIn"); knob("ampOut")
                }
                Section("Amp (Neural Amp Modeler capture)") {
                    Button { a.choose(ch: c, amp: "", cab: nil); m.refresh() } label: {
                        HStack { Text("No capture (cab only)"); Spacer(); if a.ampName(ch: c).isEmpty { Image(systemName: "checkmark") } }
                    }
                    ForEach(AmpLibrary.amps()) { it in
                        Button { a.choose(ch: c, amp: it.name, cab: nil); AmpLibrary.prepare(ch); m.refresh() } label: {
                            HStack { Text(it.name); Spacer(); if it.name == a.ampName(ch: c) { Image(systemName: "checkmark") }; if !it.bundled { Text("yours").font(.caption).foregroundColor(.secondary) } }
                        }
                        .swipeActions {
                            if !it.bundled { Button("Delete", role: .destructive) { try? FileManager.default.removeItem(at: it.url); if it.name == a.ampName(ch: c) { a.choose(ch: c, amp: "", cab: nil) }; m.refresh() } }
                            Button("Save a copy") { exporting = AmpFile(url: it.url) }.tint(.blue)
                        }
                        .contextMenu { Button("Save a copy…") { exporting = AmpFile(url: it.url) } }
                    }
                    Button("Import .nam captures (one or several)…") { importing = true }
                    if let cur = AmpLibrary.amps().first(where: { $0.name == a.ampName(ch: c) }) {
                        Button("Save a copy of \(cur.name)…") { exporting = AmpFile(url: cur.url) }
                    }
                }
                Section("Cab (impulse response)") {
                    Toggle("Cab on", isOn: Binding(get: { IosStudio.shared.paramIndex(id: "amp:\(ch)", pid: "cabOn") == 1 }, set: { IosStudio.shared.setParamIndex(id: "amp:\(ch)", pid: "cabOn", i: $0 ? 1 : 0); m.refresh() }))
                    knob("cabMix")
                    ForEach(AmpLibrary.cabs()) { it in
                        Button { a.choose(ch: c, amp: nil, cab: it.name); AmpLibrary.prepare(ch); m.refresh() } label: {
                            HStack { Text(it.name); Spacer(); if it.name == a.cabName(ch: c) { Image(systemName: "checkmark") }; if !it.bundled { Text("yours").font(.caption).foregroundColor(.secondary) } }
                        }
                        .swipeActions { if !it.bundled { Button("Delete", role: .destructive) { try? FileManager.default.removeItem(at: it.url); m.refresh() } } }
                    }
                    Button("Add your own cab impulse (.wav)…") { importing = false }
                }
                Section {
                    Text("Play a guitar or bass into the track (arm or monitor it) and it goes through the amp, then the cab. Turn Input up for more drive; Output sets how loud it comes out. No captures come with the app: add your own .nam files (most WaveNet and LSTM captures work). Swipe a capture to save a copy or delete it.")
                        .font(.footnote).foregroundColor(.secondary)
                    Button("About captures & credits") { credits = true }
                }
            }
            .navigationTitle(title)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { IosSession.shared.session.save(); dismiss() } } }
            .fileImporter(isPresented: Binding(get: { importing != nil }, set: { if !$0 { importing = nil } }),
                          allowedContentTypes: importing == true ? [AmpSheet.namType, .json, .data] : [.wav, .audio],
                          allowsMultipleSelection: true) { r in
                let amp = importing ?? true
                if case .success(let urls) = r {
                    let names = urls.compactMap { AmpLibrary.importFile($0, amp: amp) }
                    if let name = names.first {
                        a.choose(ch: c, amp: amp ? name : nil, cab: amp ? nil : name)
                        a.setOn(ch: c, on: true)
                        AmpLibrary.prepare(ch)
                        if names.count > 1 { m.say("Imported \(names.count) files") }
                    }
                    m.refresh()
                }
                importing = nil
            }
            .fileExporter(isPresented: Binding(get: { exporting != nil }, set: { if !$0 { exporting = nil } }),
                          document: exporting, contentType: AmpSheet.namType,
                          defaultFilename: exporting?.url.deletingPathExtension().lastPathComponent ?? "Capture") { r in
                if case .success = r { m.say("Saved a copy") }
                exporting = nil
            }
            .sheet(isPresented: $credits) { ScrollView { Text(AmpLibrary.credits).font(.footnote).padding() } }
        }
    }

    private func knob(_ pid: String) -> some View {
        let id = "amp:\(ch)", st = IosStudio.shared
        return VStack(alignment: .leading, spacing: 2) {
            HStack { Text(st.paramName(id: id, pid: pid)); Spacer(); Text(st.paramText(id: id, pid: pid)).foregroundColor(.secondary) }
            Slider(value: Binding(get: { Double(st.paramNorm(id: id, pid: pid)) }, set: { st.setParamNorm(id: id, pid: pid, n: Float($0)); m.refresh() }))
        }
    }
}

/// A capture file to save a copy of, as the file exporter wants it.
struct AmpFile: FileDocument {
    static var readableContentTypes: [UTType] { [UTType(filenameExtension: "nam") ?? .json] }
    let url: URL
    init(url: URL) { self.url = url }
    init(configuration: ReadConfiguration) throws { throw CocoaError(.fileReadUnsupportedScheme) }
    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper { FileWrapper(regularFileWithContents: try Data(contentsOf: url)) }
}
