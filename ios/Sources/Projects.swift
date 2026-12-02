import SwiftUI
import Shared

/// Projects on the iPhone: each is a JSON file (the blocks, the tempo, every block's sound and
/// patterns) in the app's Documents/Projects folder, so it also shows in the Files app.
enum ProjectStore {
    static var folder: URL {
        let d = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("Projects", isDirectory: true)
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }
    static func url(_ name: String) -> URL { folder.appendingPathComponent(safe(name) + ".json") }
    static func safe(_ name: String) -> String {
        let s = name.trimmingCharacters(in: .whitespaces).components(separatedBy: CharacterSet(charactersIn: "/\\:?*\"<>|")).joined(separator: "_")
        return s.isEmpty ? "Project" : s
    }
    /// The projects, newest first.
    static func list() -> [String] {
        let fm = FileManager.default
        let files = (try? fm.contentsOfDirectory(at: folder, includingPropertiesForKeys: [.contentModificationDateKey])) ?? []
        return files.filter { $0.pathExtension == "json" }
            .sorted { a, b in
                let da = (try? a.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast
                let db = (try? b.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast
                return da > db
            }
            .map { $0.deletingPathExtension().lastPathComponent }
    }
    static func save(_ name: String, blocks: [String]) {
        let json = IosStudio.shared.saveProject(name: name, blocks: blocks)
        try? json.data(using: .utf8)?.write(to: url(name), options: .atomic)
    }
    /// Opens a project: its blocks (or the default two for a new or unreadable one).
    static func open(_ name: String) -> [String] {
        guard let d = try? Data(contentsOf: url(name)), let s = String(data: d, encoding: .utf8) else { return ["gusts", "minds"] }
        let b = IosStudio.shared.loadProject(json: s)
        return b.isEmpty ? ["gusts", "minds"] : b
    }
    static func delete(_ name: String) { try? FileManager.default.removeItem(at: url(name)) }
    static func rename(_ old: String, to new: String) { try? FileManager.default.moveItem(at: url(old), to: url(new)) }
    static func unique(_ base: String) -> String {
        let all = Set(list())
        if !all.contains(base) { return base }
        var k = 2
        while all.contains("\(base) \(k)") { k += 1 }
        return "\(base) \(k)"
    }
}

/// The projects: tap one to open it; + makes a new one. Long-press for rename, duplicate, delete.
struct ProjectsView: View {
    let open: (String, Bool) -> Void
    @State private var names = ProjectStore.list()
    @State private var asking: Ask?
    @State private var text = ""
    enum Ask: Identifiable { case new, rename(String), duplicate(String); var id: String { switch self { case .new: return "n"; case .rename(let s): return "r" + s; case .duplicate(let s): return "d" + s } } }

    var body: some View {
        ZStack {
            Look.night.ignoresSafeArea()
            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    Text("PROJECTS").font(Look.head(14)).foregroundColor(.white)
                    Spacer()
                    Key(title: "+ NEW PROJECT", color: Look.green, on: true, minWidth: 160) { text = ProjectStore.unique("Project"); asking = .new }
                }
                if names.isEmpty {
                    Text("No projects yet. Make one with + NEW PROJECT.").font(Look.body(16)).foregroundColor(Look.hi).padding(.top, 20)
                }
                ScrollView {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 200), spacing: 8)], spacing: 8) {
                        ForEach(names, id: \.self) { n in
                            Text(n).font(Look.body(18)).foregroundColor(Look.ink).lineLimit(2)
                                .frame(maxWidth: .infinity, minHeight: 64).padding(.horizontal, 10).plate()
                                .onTapGesture { open(n, false) }
                                .contextMenu {
                                    Button("Rename") { text = n; asking = .rename(n) }
                                    Button("Duplicate") { text = ProjectStore.unique(n + " copy"); asking = .duplicate(n) }
                                    Button("Delete", role: .destructive) { ProjectStore.delete(n); names = ProjectStore.list() }
                                }
                        }
                    }
                }
            }
            .padding(16)
        }
        .alert(title, isPresented: Binding(get: { asking != nil }, set: { if !$0 { asking = nil } })) {
            TextField("Name", text: $text)
            Button("OK") { finish() }
            Button("Cancel", role: .cancel) { asking = nil }
        }
    }
    private var title: String {
        switch asking { case .new: return "New project"; case .rename: return "Rename"; case .duplicate: return "Duplicate as"; case .none: return "" }
    }
    private func finish() {
        let name = ProjectStore.unique(ProjectStore.safe(text))
        switch asking {
        case .new: open(name, true)
        case .rename(let old): ProjectStore.rename(old, to: name)
        case .duplicate(let old): try? FileManager.default.copyItem(at: ProjectStore.url(old), to: ProjectStore.url(name))
        case .none: break
        }
        asking = nil; names = ProjectStore.list()
    }
}
