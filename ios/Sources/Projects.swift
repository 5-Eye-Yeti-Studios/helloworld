import SwiftUI
import Shared

/// Projects on the iPhone: each is a folder in Documents/Projects (project.json, the same as Android's,
/// with samples/ and takes/ beside it), so it also shows in the Files app.
enum ProjectStore {
    static var folder: URL {
        let d = URL(fileURLWithPath: IosSession.shared.projectsFolder(), isDirectory: true)
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }
    static func url(_ name: String) -> URL { folder.appendingPathComponent(safe(name), isDirectory: true) }
    static func safe(_ name: String) -> String {
        let s = name.trimmingCharacters(in: .whitespaces).components(separatedBy: CharacterSet(charactersIn: "/\\:?*\"<>|")).joined(separator: "_")
        return s.isEmpty ? "Project" : s
    }
    /// The projects, newest first.
    static func list() -> [String] {
        let files = (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: [.contentModificationDateKey])) ?? []
        func date(_ u: URL) -> Date { (try? u.appendingPathComponent("project.json").resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast }
        return files.filter { $0.hasDirectoryPath }.sorted { date($0) > date($1) }.map { $0.lastPathComponent }
    }
    /// Opens a project (a new one if it has no project.json yet) in the shared session.
    static func open(_ name: String) {
        IosSession.shared.openProject(name: safe(name))
        IosSession.shared.saveProject()
    }
    static func delete(_ name: String) { try? FileManager.default.removeItem(at: url(name)) }
    static func rename(_ old: String, to new: String) { try? FileManager.default.moveItem(at: url(old), to: url(new)) }
    static func duplicate(_ old: String, as new: String) { try? FileManager.default.copyItem(at: url(old), to: url(new)) }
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
    let open: (String) -> Void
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
                                .onTapGesture { open(n) }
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
        case .new: open(name)
        case .rename(let old): ProjectStore.rename(old, to: name)
        case .duplicate(let old): ProjectStore.duplicate(old, as: name)
        case .none: break
        }
        asking = nil; names = ProjectStore.list()
    }
}
