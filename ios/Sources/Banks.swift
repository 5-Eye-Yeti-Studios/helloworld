import SwiftUI
import AVFoundation
import Compression
import UniformTypeIdentifiers
import Shared

/// Pickup sample banks: the 16 pads' sounds, names and settings, saved as a .foxbank (a zip of
/// bank.json plus pads/pad<N>.wav — the same file the Android app makes, so banks go both ways).
/// A plain zip of WAV files also imports: they go onto pads 1–16 in name order.
enum Banks {
    struct Bank: Identifiable {
        let name: String
        let kit: String?
        let url: URL?
        var id: String { kit ?? url?.path ?? name }
    }
    static let builtIns = [Bank(name: "Studio Kit", kit: "studio", url: nil), Bank(name: "Classic Box", kit: "classic", url: nil)]
    static var folder: URL {
        let f = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("Banks", isDirectory: true)
        try? FileManager.default.createDirectory(at: f, withIntermediateDirectories: true)
        return f
    }
    static func list() -> [Bank] {
        let files = (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? []
        return builtIns + files.filter { $0.pathExtension == "foxbank" }
            .sorted { $0.lastPathComponent.lowercased() < $1.lastPathComponent.lowercased() }
            .map { Bank(name: $0.deletingPathExtension().lastPathComponent, kit: nil, url: $0) }
    }

    /// Save the pads as they are now.
    @discardableResult
    static func save(_ name: String) -> URL? {
        let s = IosSession.shared
        var entries: [(String, [UInt8])] = [("bank.json", Array(s.session.bankJson(name: name).utf8))]
        for i in 0..<16 {
            let n = Int(s.pickupPadFrames(pad: Int32(i)))
            guard n > 0 else { continue }
            var d = [Float](repeating: 0, count: n)
            d.withUnsafeMutableBufferPointer { p in s.pickupPadInto(pad: Int32(i), p: p.baseAddress!, n: Int32(n)) }
            entries.append(("pads/pad\(i + 1).wav", wav(d, rate: Int(s.sampleRate))))
        }
        let url = folder.appendingPathComponent(ProjectStore.safe(name) + ".foxbank")
        do { try Data(Zip.write(entries)).write(to: url) } catch { return nil }
        return url
    }

    static func load(_ b: Bank) {
        if let k = b.kit { IosSession.shared.session.loadBuiltInBank(kit: k); return }
        guard let url = b.url, let data = try? Data(contentsOf: url) else { StudioModel.shared.say("Couldn't read that bank"); return }
        apply(Array(data), fallback: b.name)
    }

    /// A .foxbank or zip of WAVs into your banks (then loaded onto the pads).
    static func importFile(_ url: URL) {
        let access = url.startAccessingSecurityScopedResource()
        defer { if access { url.stopAccessingSecurityScopedResource() } }
        guard let data = try? Data(contentsOf: url) else { StudioModel.shared.say("Couldn't read that file"); return }
        let name = url.deletingPathExtension().lastPathComponent
        guard apply(Array(data), fallback: name) else { return }
        save(name)
    }

    @discardableResult
    private static func apply(_ bytes: [UInt8], fallback: String) -> Bool {
        guard let files = Zip.read(bytes) else { StudioModel.shared.say("That isn't a bank or a zip of WAV files"); return false }
        let s = IosSession.shared
        var json: String?
        var padWavs: [Int: [Float]] = [:]
        var loose: [(String, [Float])] = []
        for (path, data) in files {
            let base = (path as NSString).lastPathComponent
            if path == "bank.json" { json = String(decoding: data, as: UTF8.self); continue }
            guard base.lowercased().hasSuffix(".wav"), !base.hasPrefix("._"), let pcm = decode(data) else { continue }
            if path.hasPrefix("pads/pad"), let k = Int(base.dropFirst(3).dropLast(4)), (1...16).contains(k) { padWavs[k - 1] = pcm }
            else { loose.append(((base as NSString).deletingPathExtension, pcm)) }
        }
        if let json {
            let names = ((try? JSONSerialization.jsonObject(with: Data(json.utf8))) as? [String: Any])?["names"] as? [String] ?? []
            for (i, d) in padWavs { put(i, d, i < names.count ? names[i] : "Pad \(i + 1)") }
            s.session.bankDone(json: json)
            return true
        }
        guard !loose.isEmpty else { StudioModel.shared.say("No WAV files or 5IY bank in that file"); return false }
        for (i, (n, d)) in loose.sorted(by: { $0.0.lowercased() < $1.0.lowercased() }).prefix(16).enumerated() { put(i, d, String(n.prefix(16))) }
        s.session.bankDone(json: "{\"name\":\"\(fallback.replacingOccurrences(of: "\"", with: ""))\"}")
        return true
    }
    private static func put(_ i: Int, _ d: [Float], _ name: String) {
        var m = d
        m.withUnsafeMutableBufferPointer { p in IosSession.shared.bankPad(pad: Int32(i), p: p.baseAddress!, n: Int32(p.count), name: name) }
    }

    // ---- WAV
    static func wav(_ d: [Float], rate: Int) -> [UInt8] {
        var b = [UInt8](); b.reserveCapacity(44 + d.count * 2)
        func u32(_ v: Int) { for k in 0..<4 { b.append(UInt8((v >> (8 * k)) & 0xFF)) } }
        func u16(_ v: Int) { b.append(UInt8(v & 0xFF)); b.append(UInt8((v >> 8) & 0xFF)) }
        b += Array("RIFF".utf8); u32(36 + d.count * 2); b += Array("WAVEfmt ".utf8)
        u32(16); u16(1); u16(1); u32(rate); u32(rate * 2); u16(2); u16(16)
        b += Array("data".utf8); u32(d.count * 2)
        for v in d { u16(Int(Int16(max(-1, min(1, v)) * 32767)) & 0xFFFF) }
        return b
    }
    /// Any WAV iOS reads, to mono at the app's rate.
    static func decode(_ data: [UInt8]) -> [Float]? {
        let tmp = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".wav")
        defer { try? FileManager.default.removeItem(at: tmp) }
        guard (try? Data(data).write(to: tmp)) != nil, let f = try? AVAudioFile(forReading: tmp),
              let buf = AVAudioPCMBuffer(pcmFormat: f.processingFormat, frameCapacity: AVAudioFrameCount(min(f.length, 48_000 * 60 * 3))),
              (try? f.read(into: buf)) != nil, let ch = buf.floatChannelData else { return nil }
        let n = Int(buf.frameLength), chans = Int(buf.format.channelCount)
        var mono = [Float](repeating: 0, count: n)
        for c in 0..<chans { let p = ch[c]; for i in 0..<n { mono[i] += p[i] / Float(chans) } }
        let k = f.processingFormat.sampleRate / Double(IosSession.shared.sampleRate)
        if abs(k - 1) > 0.001 {
            let m = Int(Double(n) / k)
            mono = (0..<m).map { i in let p = Double(i) * k; let j = Int(p); let fr = Float(p - Double(j)); let a = mono[min(j, n - 1)], b = mono[min(j + 1, n - 1)]; return a + (b - a) * fr }
        }
        return mono.count > 16 ? mono : nil
    }
}

/// Just enough zip: writes stored entries, reads stored and deflated ones.
enum Zip {
    private static let crcTable: [UInt32] = (0..<256).map { n in
        var c = UInt32(n); for _ in 0..<8 { c = c & 1 != 0 ? 0xEDB88320 ^ (c >> 1) : c >> 1 }; return c
    }
    static func crc(_ d: [UInt8]) -> UInt32 { var c: UInt32 = 0xFFFFFFFF; for b in d { c = crcTable[Int((c ^ UInt32(b)) & 0xFF)] ^ (c >> 8) }; return c ^ 0xFFFFFFFF }

    static func write(_ entries: [(String, [UInt8])]) -> [UInt8] {
        var out = [UInt8](), cd = [UInt8]()
        func u32(_ a: inout [UInt8], _ v: UInt32) { for k in 0..<4 { a.append(UInt8((v >> (8 * UInt32(k))) & 0xFF)) } }
        func u16(_ a: inout [UInt8], _ v: Int) { a.append(UInt8(v & 0xFF)); a.append(UInt8((v >> 8) & 0xFF)) }
        for (name, data) in entries {
            let nm = Array(name.utf8), c = crc(data), off = UInt32(out.count), sz = UInt32(data.count)
            u32(&out, 0x04034b50); u16(&out, 20); u16(&out, 0); u16(&out, 0); u16(&out, 0); u16(&out, 0x21)
            u32(&out, c); u32(&out, sz); u32(&out, sz); u16(&out, nm.count); u16(&out, 0); out += nm; out += data
            u32(&cd, 0x02014b50); u16(&cd, 20); u16(&cd, 20); u16(&cd, 0); u16(&cd, 0); u16(&cd, 0); u16(&cd, 0x21)
            u32(&cd, c); u32(&cd, sz); u32(&cd, sz); u16(&cd, nm.count); u16(&cd, 0); u16(&cd, 0); u16(&cd, 0); u16(&cd, 0)
            u32(&cd, 0); u32(&cd, off); cd += nm
        }
        let cdOff = UInt32(out.count)
        out += cd
        u32(&out, 0x06054b50); u16(&out, 0); u16(&out, 0); u16(&out, entries.count); u16(&out, entries.count)
        u32(&out, UInt32(cd.count)); u32(&out, cdOff); u16(&out, 0)
        return out
    }

    /// Files by path (folders left out), from the central directory; nil when it isn't a zip.
    static func read(_ b: [UInt8]) -> [(String, [UInt8])]? {
        func u16(_ at: Int) -> Int { at + 1 < b.count ? Int(b[at]) | Int(b[at + 1]) << 8 : 0 }
        func u32(_ at: Int) -> Int { u16(at) | u16(at + 2) << 16 }
        guard b.count >= 22 else { return nil }
        var e = b.count - 22
        while e >= max(0, b.count - 65_557) && u32(e) != 0x06054b50 { e -= 1 }
        guard e >= 0, u32(e) == 0x06054b50 else { return nil }
        let count = u16(e + 10)
        var p = u32(e + 16)
        var out: [(String, [UInt8])] = []
        for _ in 0..<count {
            guard p + 46 <= b.count, u32(p) == 0x02014b50 else { break }
            let method = u16(p + 10), comp = u32(p + 20), size = u32(p + 24)
            let nl = u16(p + 28), xl = u16(p + 30), cl = u16(p + 32), local = u32(p + 42)
            guard p + 46 + nl <= b.count else { break }
            let name = String(decoding: b[(p + 46)..<(p + 46 + nl)], as: UTF8.self)
            p += 46 + nl + xl + cl
            guard !name.hasSuffix("/"), local + 30 <= b.count else { continue }
            let start = local + 30 + u16(local + 26) + u16(local + 28)
            guard start + comp <= b.count, size < 200_000_000 else { continue }
            let src = Array(b[start..<(start + comp)])
            if method == 0 { out.append((name, src)) }
            else if method == 8 {
                var dst = [UInt8](repeating: 0, count: max(size, 1))
                let got = src.withUnsafeBufferPointer { s in dst.withUnsafeMutableBufferPointer { d in
                    compression_decode_buffer(d.baseAddress!, size, s.baseAddress!, comp, nil, COMPRESSION_ZLIB) } }
                if got == size { out.append((name, dst)) }
            }
        }
        return out
    }
}

/// The bank list: load one onto the pads, save the pads as a bank, import or share one.
struct BanksSheet: View {
    @Environment(\.dismiss) private var dismiss
    @State private var banks = Banks.list()
    @State private var naming = false
    @State private var name = "My bank"
    @State private var importing = false
    @State private var sharing: SongFile?
    private static let types: [UTType] = [.zip, UTType(filenameExtension: "foxbank") ?? .data, .data]
    var body: some View {
        NavigationStack {
            List {
                Section {
                    Button("Save the pads as a bank…") { naming = true }
                    Button("Import a bank or a zip of WAVs…") { importing = true }
                }
                Section("Banks") {
                    ForEach(banks) { b in
                        Button { Banks.load(b); dismiss() } label: {
                            HStack { Text(b.name); Spacer(); if b.kit != nil { Text("built in").font(.caption).foregroundColor(.secondary) } }
                        }
                        .swipeActions {
                            if let u = b.url {
                                Button("Delete", role: .destructive) { try? FileManager.default.removeItem(at: u); banks = Banks.list() }
                                Button("Share") { sharing = SongFile(url: u) }.tint(.blue)
                            }
                        }
                        .contextMenu {
                            if let u = b.url {
                                Button("Share…") { sharing = SongFile(url: u) }
                                Button("Delete", role: .destructive) { try? FileManager.default.removeItem(at: u); banks = Banks.list() }
                            }
                        }
                    }
                }
                Section { Text("A bank is all 16 pads: their sounds, names and settings. Banks are .foxbank files, the same as the Android app's, so you can send them between the two. Swipe a bank to share or delete it.").font(.footnote).foregroundColor(.secondary) }
            }
            .navigationTitle("Pickup banks")
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } } }
            .alert("Name the bank", isPresented: $naming) {
                TextField("Name", text: $name)
                Button("Save") {
                    if Banks.save(name) != nil { StudioModel.shared.say("Saved the bank \(name)") } else { StudioModel.shared.say("Couldn't save the bank") }
                    banks = Banks.list()
                }
                Button("Cancel", role: .cancel) {}
            }
            .fileImporter(isPresented: $importing, allowedContentTypes: BanksSheet.types) { r in
                if case .success(let url) = r { Banks.importFile(url); banks = Banks.list() }
            }
            .sheet(item: $sharing) { f in ShareSheet(items: [f.url]) }
        }
    }
}
