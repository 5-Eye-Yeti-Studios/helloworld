import SwiftUI
import Shared

// Chord palettes (from PHAGE, the Virus TI2 app), the same as on Android: the 7 chord keys are a
// palette that follows the key. ♫ loads a genre or saved palette, saves one, or starts editing;
// while editing, tap a chord key to change that slot "on the rails".

struct SlotId: Identifiable { let id: Int }

final class PaletteEdit: ObservableObject {
    static let shared = PaletteEdit()
    @Published var editing = false
    @Published var menu = false
    @Published var slot: SlotId?
}

/// Saved palettes: JSON files in Documents/Chord Palettes (the same JSON as Android's).
enum PaletteFiles {
    static var dir: URL {
        let d = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("Chord Palettes", isDirectory: true)
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }
    struct Item: Identifiable { let url: URL; let name: String; let scale: String; var id: String { url.path } }
    static func list() -> [Item] {
        let s = IosSession.shared.session
        let urls = (try? FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil)) ?? []
        return urls.filter { $0.pathExtension.lowercased() == "json" }.compactMap { u in
            guard let t = try? String(contentsOf: u) else { return nil }
            return Item(url: u, name: s.paletteNameOf(text: t), scale: s.paletteScaleOf(text: t))
        }.sorted { $0.name.lowercased() < $1.name.lowercased() }
    }
    static func save(_ name: String) {
        let json = IosSession.shared.session.paletteJson(name: name)
        try? json.write(to: dir.appendingPathComponent(ProjectStore.safe(name) + ".json"), atomically: true, encoding: .utf8)
    }
}

struct PaletteMenu: View {
    @Environment(\.dismiss) private var dismiss
    @ObservedObject private var m = StudioModel.shared
    @State private var naming = false
    @State private var name = ""
    @State private var mine = PaletteFiles.list()
    private var s: Session { m.s }

    var body: some View {
        let _ = m.tick
        NavigationStack {
            List {
                Section {
                    Button("✎  Edit chords: tap a chord key to change it") { PaletteEdit.shared.editing = true; dismiss() }
                    Button("Save this palette as…") { name = s.paletteName().replacingOccurrences(of: " (edited)", with: ""); naming = true }
                }
                Section("Genre palettes (they set the scale they were written for)") {
                    ForEach(Array(s.builtInPaletteNames().enumerated()), id: \.offset) { i, n in
                        Button { s.useBuiltIn(i: Int32(i)); m.refresh(); dismiss() } label: {
                            HStack { Text("♫  " + n); Spacer(); if n.hasPrefix(s.paletteName() + "  ") || n == s.paletteName() { Image(systemName: "checkmark") } }
                        }
                    }
                }
                if !mine.isEmpty {
                    Section("Yours (swipe to delete)") {
                        ForEach(mine) { it in
                            Button {
                                if let t = try? String(contentsOf: it.url) { s.usePaletteJson(text: t); m.refresh() }
                                dismiss()
                            } label: { HStack { Text("★  " + it.name); Spacer(); Text(it.scale).font(.caption).foregroundColor(.secondary) } }
                            .swipeActions { Button("Delete", role: .destructive) { try? FileManager.default.removeItem(at: it.url); mine = PaletteFiles.list() } }
                        }
                    }
                }
                Section {
                    Text("Palettes follow the key: change Key or Scale and every chord moves with it. Each slot is a scale degree, the scale it comes from (home, or borrowed from a parallel scale such as Minor or Mixolydian), a chord type and a voicing. The 7th switch turns triads into 7ths, sus4 into 7sus4 and add9 into 9.")
                        .font(.footnote).foregroundColor(.secondary)
                }
            }
            .navigationTitle("Chords: " + s.paletteName())
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Close") { dismiss() } } }
            .alert("Save chord palette as", isPresented: $naming) {
                TextField("Name", text: $name)
                Button("Save") {
                    let n = name.trimmingCharacters(in: .whitespaces)
                    if !n.isEmpty { PaletteFiles.save(n); mine = PaletteFiles.list(); m.say("Saved \"\(n)\""); m.refresh() }
                }
                Button("Cancel", role: .cancel) {}
            }
        }
    }
}

/// One slot "on the rails": root degree, where it comes from, in-key or colour type, voicing.
/// Every choice is built from the current key and plays when you tap it.
struct SlotEditor: View {
    let index: Int
    @Environment(\.dismiss) private var dismiss
    @ObservedObject private var m = StudioModel.shared
    @State private var degree = 0
    @State private var source = ""
    @State private var type = "triad"
    @State private var voicing = 0
    @State private var original: (Int, String, String, Int)?
    @State private var kept = false
    private var s: Session { m.s }
    private let roman = ["I", "II", "III", "IV", "V", "VI", "VII"]

    private func pv(_ d: Int, _ src: String, _ t: String, _ v: Int, sev: Bool = true) -> [String] {
        s.preview(degree: Int32(d), source: src, type: t, voicing: Int32(v), withSeventh: sev)
    }
    private func choose(_ f: () -> Void) {
        f()
        s.setSlot(i: Int32(index), degree: Int32(degree), source: source, type: type, voicing: Int32(voicing))
        s.audition(degree: Int32(degree), source: source, type: type, voicing: Int32(voicing))
    }
    private func grid(_ cols: Int, _ items: [(String, Color, Bool)], pick: @escaping (Int) -> Void) -> some View {
        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 4), count: cols), spacing: 4) {
            ForEach(Array(items.enumerated()), id: \.offset) { k, it in
                Button { pick(k) } label: {
                    Text(it.0).font(.system(size: 13, weight: it.2 ? .bold : .regular)).lineLimit(2).minimumScaleFactor(0.7)
                        .frame(maxWidth: .infinity, minHeight: 36)
                        .foregroundColor(it.2 ? .white : .primary)
                        .background(RoundedRectangle(cornerRadius: 6).fill(it.2 ? it.1 : it.1.opacity(0.18)))
                }.buttonStyle(.plain)
            }
        }
    }

    var body: some View {
        let _ = m.tick
        let now = pv(degree, source, type, voicing)
        let home = s.homeScaleName()
        let srcs = [""] + s.sourceNames()
        let inKey = s.inKeyTypes(), colour = s.colourTypes()
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 8) {
                    Text("\(now[1])   \(now[0])").font(.title2.bold())
                    Text(now[2] + (now[3] == "1" ? "   ·  borrowed from \(source)" : "") + (now[4] == "1" && now[3] != "1" ? "   ·  colour notes outside the scale" : ""))
                        .font(.footnote).foregroundColor(now[3] == "1" ? .orange : .secondary)
                    header("ROOT  (the scale degree it sits on)")
                    grid(4, (0..<7).map { d in let p = pv(d, source, "triad", 0, sev: false); return ("\(p[1]) \(p[0])", Color.teal, degree == d) }) { d in choose { degree = d } }
                    header("FROM  (home scale, or borrowed from a parallel scale on the same key)")
                    grid(3, srcs.map { src in
                        (src.isEmpty ? "Home · \(home)" : "\(src) · \(pv(degree, src, type, voicing)[0])", src.isEmpty ? Color.green : Color.orange, source == src)
                    }) { k in choose { source = srcs[k] } }
                    header("IN KEY  (built from the scale's own notes)")
                    grid(3, inKey.map { t in ("\(s.typeLabel(id: t)) · \(pv(degree, source, t, voicing, sev: false)[0])", Color.teal, type == t) }) { k in choose { type = inKey[k] } }
                    header("COLOUR  (fixed shapes on this root; ● = notes outside the scale)")
                    grid(4, colour.map { t in let p = pv(degree, source, t, voicing, sev: false); return ((p[4] == "1" ? "● " : "") + p[0], p[4] == "1" ? Color.pink : Color.purple, type == t) }) { k in choose { type = colour[k] } }
                    header("VOICING")
                    grid(5, s.voicingNames().enumerated().map { v, n in (n, Color.orange, voicing == v) }) { v in choose { voicing = v } }
                    HStack {
                        Button("▶ Hear it") { s.audition(degree: Int32(degree), source: source, type: type, voicing: Int32(voicing)) }
                        Spacer()
                        Button("Reset to plain \(roman[index])") { choose { degree = index; source = ""; type = "triad"; voicing = 0 } }
                    }.padding(.top, 8)
                }.padding()
            }
            .navigationTitle("Chord slot \(index + 1)")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") {
                        kept = true
                        s.setSlot(i: Int32(index), degree: Int32(degree), source: source, type: type, voicing: Int32(voicing))
                        s.markEdited(); dismiss()
                    }
                }
            }
        }
        .onAppear {
            let i = Int32(index)
            degree = Int(s.slotDegree(i: i)); source = s.slotSource(i: i); type = s.slotType(i: i); voicing = Int(s.slotVoicing(i: i))
            original = (degree, source, type, voicing)
        }
        .onDisappear {
            if !kept, let o = original { s.setSlot(i: Int32(index), degree: Int32(o.0), source: o.1, type: o.2, voicing: Int32(o.3)) }
            m.refresh()
        }
    }

    private func header(_ t: String) -> some View { Text(t).font(.caption.bold()).foregroundColor(.secondary).padding(.top, 6) }
}
