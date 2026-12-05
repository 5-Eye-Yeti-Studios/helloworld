import SwiftUI
import UIKit
import Vision
import PencilKit
import PhotosUI

// The notebook: the same memo books as the Android app. Write on a line with a finger or an Apple
// Pencil and a moment later it's set in a handwritten font on that line. Tap to put the cursor
// somewhere; TYPE opens the keyboard there. The eraser takes out whole words; a line through
// words crosses them out; a tick becomes a ✓. Draw a box over empty lines and it becomes a sketch
// window (4:3 wide, square or 3:4 tall); tap it to draw in it.
//
// Books are kept in Documents/Notebooks (books.json, one JSON file a book, and each sketch's
// drawing and picture), in the same JSON layout as Android's.

// MARK: - Memo books

final class NoteSketch {
    let id: String
    var line: Int, x: CGFloat, w: CGFloat, lines: Int
    let square: Bool, tall: Bool
    init(id: String, line: Int, x: CGFloat, w: CGFloat, lines: Int, square: Bool, tall: Bool) {
        self.id = id; self.line = line; self.x = x; self.w = w; self.lines = lines; self.square = square; self.tall = tall
    }
    var ratio: CGFloat { tall ? 4.0 / 3.0 : square ? 1 : 0.75 }
    func covers(_ l: Int) -> Bool { l >= line && l < line + lines }
    func clone() -> NoteSketch { NoteSketch(id: id, line: line, x: x, w: w, lines: lines, square: square, tall: tall) }
    var json: [String: Any] { ["id": id, "line": line, "x": Double(x), "w": Double(w), "lines": lines, "square": square, "tall": tall] }
    static func from(_ o: [String: Any]) -> NoteSketch? {
        guard let id = o["id"] as? String else { return nil }
        return NoteSketch(id: id, line: (o["line"] as? NSNumber)?.intValue ?? 0, x: CGFloat((o["x"] as? NSNumber)?.doubleValue ?? 0),
                          w: CGFloat((o["w"] as? NSNumber)?.doubleValue ?? 0.5), lines: (o["lines"] as? NSNumber)?.intValue ?? 3,
                          square: (o["square"] as? Bool) ?? false, tall: (o["tall"] as? Bool) ?? false)
    }
}

final class NotePage {
    let id: String
    var lines: [String]
    var sketches: [NoteSketch]
    init(id: String = Notes.newId(), lines: [String] = Array(repeating: "", count: Notes.lines), sketches: [NoteSketch] = []) {
        self.id = id; self.lines = lines; self.sketches = sketches
    }
    var empty: Bool { sketches.isEmpty && lines.allSatisfy { $0.trimmingCharacters(in: .whitespaces).isEmpty } }
    func snapshot() -> NotePage { NotePage(id: id, lines: lines, sketches: sketches.map { $0.clone() }) }
    var json: [String: Any] { ["id": id, "lines": lines, "sketches": sketches.map { $0.json }] }
    /// A page from the file; one written with more lines a page is split into pages of `Notes.lines`.
    static func split(_ o: [String: Any]) -> [NotePage] {
        let raw: [Any] = (o["lines"] as? [Any]) ?? []
        let arr: [String] = raw.map { ($0 as? String) ?? "" }
        let sk = ((o["sketches"] as? [[String: Any]]) ?? []).compactMap { NoteSketch.from($0) }
        let chunks = max(1, (arr.count + Notes.lines - 1) / Notes.lines)
        let n = Notes.lines
        var out: [NotePage] = []
        for c in 0..<chunks {
            var ls: [String] = []
            for i in 0..<n { let k = c * n + i; ls.append(k < arr.count ? arr[k] : "") }
            var mine: [NoteSketch] = []
            for s in sk where s.line / n == c {
                let line = s.line - c * n
                mine.append(NoteSketch(id: s.id, line: line, x: s.x, w: s.w, lines: min(s.lines, n - line), square: s.square, tall: s.tall))
            }
            let pid: String = c == 0 ? ((o["id"] as? String) ?? Notes.newId()) : Notes.newId()
            out.append(NotePage(id: pid, lines: ls, sketches: mine))
        }
        return out
    }
}

final class NoteBook {
    let id: String
    var name: String
    var cover: Int
    var pages: [NotePage]
    var bookmarks: [String]
    var current: Int
    init(id: String, name: String, cover: Int, pages: [NotePage], bookmarks: [String], current: Int) {
        self.id = id; self.name = name; self.cover = cover; self.pages = pages; self.bookmarks = bookmarks; self.current = current
    }
    var page: NotePage { pages[max(0, min(current, pages.count - 1))] }
    var json: [String: Any] { ["id": id, "name": name, "cover": cover, "current": current, "pages": pages.map { $0.json }, "bookmarks": bookmarks, "layout": 3] }
    static func from(_ o: [String: Any]) -> NoteBook? {
        guard let id = o["id"] as? String else { return nil }
        var ps = ((o["pages"] as? [[String: Any]]) ?? []).flatMap { NotePage.split($0) }
        if ps.isEmpty { ps = [NotePage()] }
        return NoteBook(id: id, name: (o["name"] as? String) ?? "Memo", cover: (o["cover"] as? NSNumber)?.intValue ?? Notes.covers[0],
                        pages: ps, bookmarks: (o["bookmarks"] as? [String]) ?? [], current: (o["current"] as? NSNumber)?.intValue ?? 0)
    }
}

enum Notes {
    static let lines = 10
    /// Width ÷ height of a page (on screen and in the PDF), so a line holds the same words in both.
    static let aspect: CGFloat = 1.1
    /// Cover colours, in order for new books: oxblood, navy, forest, mustard, black (ARGB, as on Android).
    static let covers: [Int] = [0xFF7A2630, 0xFF27355E, 0xFF2E5240, 0xFFB8862C, 0xFF26242A].map { Int(Int32(bitPattern: UInt32($0))) }
    static var books: [NoteBook] = []
    static var book: NoteBook!
    static func newId() -> String { String(UUID().uuidString.lowercased().replacingOccurrences(of: "-", with: "").prefix(12)) }

    static let dir: URL = {
        let d = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("Notebooks", isDirectory: true)
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }()
    private static func read(_ name: String) -> [String: Any]? {
        guard let d = try? Data(contentsOf: dir.appendingPathComponent(name)) else { return nil }
        return (try? JSONSerialization.jsonObject(with: d)) as? [String: Any]
    }
    private static func write(_ name: String, _ o: [String: Any]) {
        if let d = try? JSONSerialization.data(withJSONObject: o) { try? d.write(to: dir.appendingPathComponent(name), options: .atomic) }
    }

    private static var loaded = false
    static func load() {
        if loaded { return }
        loaded = true
        let index = read("books.json")
        for id in (index?["order"] as? [String]) ?? [] { if let o = read(id + ".json"), let b = NoteBook.from(o) { books.append(b) } }
        if books.isEmpty { books.append(NoteBook(id: newId(), name: "Memo book", cover: covers[0], pages: [NotePage()], bookmarks: [], current: 0)) }
        book = books.first { $0.id == (index?["current"] as? String) } ?? books[0]
    }
    static func select(_ b: NoteBook) { book = b; saveIndex() }
    @discardableResult static func create(_ name: String) -> NoteBook {
        let n = name.trimmingCharacters(in: .whitespaces)
        let b = NoteBook(id: newId(), name: n.isEmpty ? "Memo book" : n, cover: covers[books.count % covers.count], pages: [NotePage()], bookmarks: [], current: 0)
        books.append(b); book = b; save(b); return b
    }
    static func delete(_ b: NoteBook) {
        for p in b.pages { for s in p.sketches { deleteSketchFiles(s.id) } }
        try? FileManager.default.removeItem(at: dir.appendingPathComponent(b.id + ".json"))
        books.removeAll { $0 === b }
        if books.isEmpty { books.append(NoteBook(id: newId(), name: "Memo book", cover: covers[0], pages: [NotePage()], bookmarks: [], current: 0)) }
        book = books[0]; save(book)
    }
    static func save(_ b: NoteBook? = nil) {
        guard let b = b ?? book else { return }
        write(b.id + ".json", b.json)
        saveIndex()
    }
    private static func saveIndex() { write("books.json", ["order": books.map { $0.id }, "current": book?.id ?? ""]) }

    // ---- sketches: the drawing (PencilKit) and the finished picture (PNG)
    static func drawingURL(_ id: String) -> URL { dir.appendingPathComponent("sketch_\(id).drawing") }
    static func pngURL(_ id: String) -> URL { dir.appendingPathComponent("sketch_\(id).png") }
    private static var thumbs: [String: UIImage] = [:]
    static func thumb(_ id: String) -> UIImage? {
        if let t = thumbs[id] { return t }
        guard let t = UIImage(contentsOfFile: pngURL(id).path) else { return nil }
        thumbs[id] = t; return t
    }
    static func saveSketch(_ id: String, drawing: PKDrawing, picture: UIImage) {
        try? drawing.dataRepresentation().write(to: drawingURL(id))
        try? picture.pngData()?.write(to: pngURL(id))
        thumbs[id] = picture
    }
    static func deleteSketchFiles(_ id: String) {
        try? FileManager.default.removeItem(at: drawingURL(id)); try? FileManager.default.removeItem(at: pngURL(id)); thumbs[id] = nil
        PageAnims.remove(id)
    }
}

// MARK: - The page: where everything sits, and how it's drawn

struct PageGeo {
    let paper: CGRect
    var firstRule: CGFloat { paper.minY + paper.height * 0.07 }
    var lineH: CGFloat { paper.height * 0.89 / CGFloat(Notes.lines) }
    var marginX: CGFloat { paper.minX + paper.width * 0.1 }
    var textL: CGFloat { paper.minX + paper.width * 0.12 }
    var textR: CGFloat { paper.maxX - paper.width * 0.04 }
    var textW: CGFloat { textR - textL }
    var bottom: CGFloat { firstRule + lineH * CGFloat(Notes.lines) }
    func lineTop(_ i: Int) -> CGFloat { firstRule + CGFloat(i) * lineH }
    func lineAt(_ y: CGFloat) -> Int { max(0, min(Notes.lines - 1, Int((y - firstRule) / lineH))) }
    func sketchRect(_ s: NoteSketch) -> CGRect {
        let t = lineTop(s.line) + lineH * 0.12, b = lineTop(s.line + s.lines) - lineH * 0.12
        let w = min((b - t) / s.ratio, textW)
        let l = min(textL + s.x * textW, textR - w)
        return CGRect(x: l, y: t, width: w, height: b - t)
    }
    /// Big, easy handwriting sized to the line's width, never taller than the line allows.
    var font: UIFont {
        let size = min(textW * 0.1, lineH * 0.8)
        return UIFont(name: "CoveredByYourGrace", size: size) ?? UIFont(name: "Noteworthy-Light", size: size * 0.8) ?? .systemFont(ofSize: size * 0.7)
    }
}

enum PageArt {
    static let paper = UIColor(red: 0.984, green: 0.965, blue: 0.902, alpha: 1)
    static let rule = UIColor(red: 0.659, green: 0.765, blue: 0.871, alpha: 1)
    static let margin = UIColor(red: 0.89, green: 0.604, blue: 0.604, alpha: 1)
    static let ink = UIColor(red: 0.137, green: 0.188, blue: 0.431, alpha: 1)
    static let mark = UIColor(red: 0.957, green: 0.827, blue: 0.369, alpha: 0.4)

    static func color(_ argb: Int) -> UIColor {
        let v = UInt32(truncatingIfNeeded: argb)
        return UIColor(red: CGFloat(v >> 16 & 255) / 255, green: CGFloat(v >> 8 & 255) / 255, blue: CGFloat(v & 255) / 255, alpha: 1)
    }

    /// The width of the first `n` characters of a line, as set in the font.
    static func width(_ s: String, _ n: Int? = nil, _ font: UIFont) -> CGFloat {
        let k = n ?? s.count
        if k <= 0 { return 0 }
        return (String(s.prefix(k)) as NSString).size(withAttributes: [.font: font]).width
    }

    static func draw(_ c: CGContext, _ g: PageGeo, _ page: NotePage, number: Int, highlight: String? = nil, bookmarked: Bool = false) {
        let f = g.font
        c.setFillColor(paper.cgColor); c.fill(g.paper)
        // the glued edge at the top of the pad
        c.setFillColor(UIColor(white: 0, alpha: 0.06).cgColor); c.fill(CGRect(x: g.paper.minX, y: g.paper.minY, width: g.paper.width, height: g.paper.height * 0.025))
        // the rules and the margin
        c.setLineWidth(1)
        c.setStrokeColor(rule.cgColor)
        for i in 1...Notes.lines {
            let y = g.lineTop(i)
            if page.sketches.contains(where: { $0.covers(i - 1) && $0.covers(i) }) { continue }
            c.move(to: CGPoint(x: g.paper.minX, y: y)); c.addLine(to: CGPoint(x: g.paper.maxX, y: y))
        }
        c.strokePath()
        c.setStrokeColor(margin.cgColor); c.setLineWidth(1.4)
        c.move(to: CGPoint(x: g.marginX, y: g.paper.minY)); c.addLine(to: CGPoint(x: g.marginX, y: g.paper.maxY)); c.strokePath()
        // the words
        let attrs: [NSAttributedString.Key: Any] = [.font: f, .foregroundColor: ink]
        for (i, s) in page.lines.enumerated() where !s.isEmpty {
            let base = g.lineTop(i + 1) - g.lineH * 0.2
            if let h = highlight, !h.isEmpty {
                var from = s.startIndex
                while let r = s.range(of: h, options: .caseInsensitive, range: from..<s.endIndex) {
                    let a = s.distance(from: s.startIndex, to: r.lowerBound), b = s.distance(from: s.startIndex, to: r.upperBound)
                    let x0 = g.textL + width(s, a, f), x1 = g.textL + width(s, b, f)
                    c.setFillColor(mark.cgColor); c.fill(CGRect(x: x0, y: g.lineTop(i) + g.lineH * 0.1, width: x1 - x0, height: g.lineH * 0.85))
                    from = r.upperBound
                }
            }
            (s as NSString).draw(at: CGPoint(x: g.textL, y: base - f.ascender), withAttributes: attrs)
        }
        // sketch windows
        for s in page.sketches {
            let r = g.sketchRect(s)
            c.setFillColor(UIColor.white.cgColor); c.fill(r)
            if let img = PageAnims.frameNow(s.id) ?? Notes.thumb(s.id) { UIGraphicsPushContext(c); img.draw(in: r); UIGraphicsPopContext() }
            else {
                let t = "tap to draw" as NSString
                let a: [NSAttributedString.Key: Any] = [.font: f.withSize(f.pointSize * 0.6), .foregroundColor: rule]
                let sz = t.size(withAttributes: a)
                t.draw(at: CGPoint(x: r.midX - sz.width / 2, y: r.midY - sz.height / 2), withAttributes: a)
            }
            c.setStrokeColor(ink.withAlphaComponent(0.55).cgColor); c.setLineWidth(1.5); c.stroke(r)
        }
        // the page number, and a ribbon if it's bookmarked
        let n = "\(number)" as NSString
        let na: [NSAttributedString.Key: Any] = [.font: f.withSize(f.pointSize * 0.55), .foregroundColor: rule]
        let ns = n.size(withAttributes: na)
        n.draw(at: CGPoint(x: g.paper.maxX - ns.width - g.paper.width * 0.03, y: g.paper.maxY - ns.height - 2), withAttributes: na)
        if bookmarked {
            let x = g.paper.maxX - g.paper.width * 0.12, w = g.paper.width * 0.045, h = g.paper.height * 0.12
            c.setFillColor(UIColor(red: 0.8, green: 0.2, blue: 0.22, alpha: 1).cgColor)
            c.move(to: CGPoint(x: x, y: g.paper.minY)); c.addLine(to: CGPoint(x: x + w, y: g.paper.minY)); c.addLine(to: CGPoint(x: x + w, y: g.paper.minY + h))
            c.addLine(to: CGPoint(x: x + w / 2, y: g.paper.minY + h - w * 0.6)); c.addLine(to: CGPoint(x: x, y: g.paper.minY + h)); c.closePath(); c.fillPath()
        }
    }
}

// MARK: - Handwriting → text (Apple's on-device Vision text recognition)

enum Handwriting {
    /// Strokes (points in page coordinates) are drawn as dark ink on white and read.
    static func recognize(_ strokes: [[CGPoint]], lineH: CGFloat, done: @escaping (String?) -> Void) {
        var box = CGRect.null
        for s in strokes { for p in s { box = box.union(CGRect(origin: p, size: .zero)) } }
        if box.isNull { done(nil); return }
        let pad = lineH * 0.4
        box = box.insetBy(dx: -pad, dy: -pad)
        let scale = max(1, min(4, 160 / max(box.height, 1)))
        let size = CGSize(width: box.width * scale, height: box.height * scale)
        let fmt = UIGraphicsImageRendererFormat(); fmt.scale = 1; fmt.opaque = true
        let img = UIGraphicsImageRenderer(size: size, format: fmt).image { ctx in
            let c = ctx.cgContext
            c.setFillColor(UIColor.white.cgColor); c.fill(CGRect(origin: .zero, size: size))
            c.setStrokeColor(UIColor.black.cgColor); c.setLineWidth(max(3, lineH * 0.06 * scale)); c.setLineCap(.round); c.setLineJoin(.round)
            for s in strokes {
                guard let f = s.first else { continue }
                c.move(to: CGPoint(x: (f.x - box.minX) * scale, y: (f.y - box.minY) * scale))
                if s.count == 1 { c.addLine(to: CGPoint(x: (f.x - box.minX) * scale + 0.5, y: (f.y - box.minY) * scale)) }
                for p in s.dropFirst() { c.addLine(to: CGPoint(x: (p.x - box.minX) * scale, y: (p.y - box.minY) * scale)) }
                c.strokePath()
            }
        }
        guard let cg = img.cgImage else { done(nil); return }
        DispatchQueue.global(qos: .userInitiated).async {
            let req = VNRecognizeTextRequest()
            req.recognitionLevel = .accurate
            req.usesLanguageCorrection = true
            req.minimumTextHeight = 0.2
            try? VNImageRequestHandler(cgImage: cg, options: [:]).perform([req])
            let obs = (req.results ?? []).sorted { $0.boundingBox.minX < $1.boundingBox.minX }
            let text = obs.compactMap { $0.topCandidates(1).first?.string }.joined(separator: " ")
            DispatchQueue.main.async { done(text.isEmpty ? nil : text) }
        }
    }
}

// MARK: - The pad

/// The memo page you write on (UIKit, for the pencil and the keyboard).
final class NotePadView: UIView, UIKeyInput {
    var onChange: (() -> Void)?
    var openSketch: ((NoteSketch) -> Void)?
    var say: ((String) -> Void)?
    var eraser = false { didSet { onChange?() } }

    private var book: NoteBook { Notes.book }
    private var page: NotePage { book.page }
    private var pageNo: Int { book.current }
    private var g = PageGeo(paper: .zero)
    private var font: UIFont = .systemFont(ofSize: 20)

    private var pending: [[CGPoint]] = []
    private var cur: [CGPoint]? = nil
    private var curStart: TimeInterval = 0
    private var reading = false
    private var readTimer: Timer?
    private var caretLine = -1, caretIdx = 0, caretPage = -1
    var highlight: String?
    private var undo: [(String, Int, NotePage)] = []

    private enum Mode { case none, ink, erase, swipe, sketch, two }
    private var mode = Mode.none
    private var down = CGPoint.zero
    private var twoY: CGFloat = 0
    private var touchSketch: NoteSketch?
    private var longTimer: Timer?
    private var longFired = false

    override init(frame: CGRect) {
        super.init(frame: frame)
        isMultipleTouchEnabled = true
        backgroundColor = .clear
        contentMode = .redraw
        Notes.load()
        // animated sketches play on the page
        ticker = Timer.scheduledTimer(withTimeInterval: 1.0 / 24, repeats: true) { [weak self] _ in
            guard let self = self, self.window != nil, self.page.sketches.contains(where: { PageAnims.get($0.id) != nil }) else { return }
            for sk in self.page.sketches where PageAnims.get(sk.id) != nil { self.setNeedsDisplay(self.g.sketchRect(sk).insetBy(dx: -2, dy: -2)) }
        }
    }
    private var ticker: Timer?
    deinit { ticker?.invalidate() }

    /// A new sketch window in the first empty lines with room for it (this page, else the next empty one), or nil.
    func placeWindow(square: Bool, tall: Bool) -> NoteSketch? {
        guard g.paper.width > 10 else { return nil }
        flushPending()
        let ratio: CGFloat = tall ? 4.0 / 3.0 : square ? 1 : 0.75
        var wd = g.textW * (tall ? 0.55 : square ? 0.65 : 0.85)
        var lines = max(3, Int(ceil(wd * ratio / g.lineH)))
        if lines > Notes.lines - 1 { lines = Notes.lines - 1 }
        wd = min(wd, (CGFloat(lines) * g.lineH - g.lineH * 0.24) / ratio)
        func free(_ p: NotePage) -> Int? {
            (0...(Notes.lines - lines)).first { l0 in
                !(l0..<(l0 + lines)).contains { !p.lines[$0].trimmingCharacters(in: .whitespaces).isEmpty } &&
                !p.sketches.contains { l0 < $0.line + $0.lines && $0.line < l0 + lines }
            }
        }
        var idx = book.current
        var l0 = free(page)
        if l0 == nil, let e = book.pages.indices.first(where: { $0 > book.current && book.pages[$0].empty }) { idx = e; l0 = 0 }
        guard let line0 = l0 else { say?("No room on this page: turn to an empty one"); return nil }
        pushUndo()
        let sk = NoteSketch(id: Notes.newId(), line: line0, x: 0, w: wd / g.textW, lines: lines, square: square, tall: tall)
        book.pages[idx].sketches.append(sk)
        if idx != book.current { goTo(book, idx) }
        Notes.save(); setNeedsDisplay()
        return sk
    }
    required init?(coder: NSCoder) { fatalError() }

    override func layoutSubviews() {
        super.layoutSubviews()
        let m: CGFloat = 4
        var ph = bounds.height - m * 2, pw = ph * Notes.aspect
        if pw > bounds.width - m * 2 { pw = bounds.width - m * 2; ph = pw / Notes.aspect }
        g = PageGeo(paper: CGRect(x: (bounds.width - pw) / 2, y: (bounds.height - ph) / 2, width: pw, height: ph))
        font = g.font
        setNeedsDisplay()
    }

    private func w(_ s: String, _ n: Int? = nil) -> CGFloat { PageArt.width(s, n, font) }

    // ---- drawing
    override func draw(_ rect: CGRect) {
        guard let c = UIGraphicsGetCurrentContext(), g.paper.width > 10 else { return }
        // the cover peeking out, and the pad's shadow
        c.setFillColor(UIColor(white: 0, alpha: 0.35).cgColor); c.fill(g.paper.offsetBy(dx: 3, dy: 5))
        c.setFillColor(PageArt.color(book.cover).cgColor); c.fill(g.paper.insetBy(dx: -3, dy: -2).offsetBy(dx: 0, dy: 1))
        PageArt.draw(c, g, page, number: pageNo + 1, highlight: highlight, bookmarked: book.bookmarks.contains(page.id))
        // the cursor
        if caretPage == pageNo && caretLine >= 0 && caretLine < Notes.lines {
            let s = page.lines[caretLine]
            let x = g.textL + w(s, min(caretIdx, s.count))
            c.setFillColor(PageArt.ink.withAlphaComponent(isFirstResponder ? 0.9 : 0.5).cgColor)
            c.fill(CGRect(x: x, y: g.lineTop(caretLine) + g.lineH * 0.15, width: 2, height: g.lineH * 0.75))
        }
        // ink still to be read, and the stroke being written
        c.setStrokeColor((reading ? PageArt.ink.withAlphaComponent(0.45) : PageArt.ink).cgColor)
        c.setLineWidth(max(2, g.lineH * 0.07)); c.setLineCap(.round); c.setLineJoin(.round)
        for s in pending + (cur.map { [$0] } ?? []) {
            guard let f = s.first else { continue }
            c.move(to: CGPoint(x: f.x + g.paper.minX, y: f.y + g.paper.minY))
            for p in s.dropFirst() { c.addLine(to: CGPoint(x: p.x + g.paper.minX, y: p.y + g.paper.minY)) }
            if s.count == 1 { c.addLine(to: CGPoint(x: f.x + g.paper.minX + 0.5, y: f.y + g.paper.minY)) }
            c.strokePath()
        }
    }

    // ---- touch
    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        let all = event?.touches(for: self) ?? touches
        if all.count >= 2 {
            cur = nil; longTimer?.invalidate(); mode = .two
            twoY = all.map { $0.location(in: self).y }.reduce(0, +) / CGFloat(all.count)
            setNeedsDisplay(); return
        }
        guard let t = touches.first else { return }
        let p = t.location(in: self)
        down = p; longFired = false; highlight = nil
        if !g.paper.contains(p) || p.x < g.marginX || p.y < g.firstRule || p.y > g.bottom { mode = .swipe; return }
        if let sk = page.sketches.first(where: { g.sketchRect($0).contains(p) }) {
            touchSketch = sk; mode = .sketch
            longTimer?.invalidate()
            longTimer = Timer.scheduledTimer(withTimeInterval: 0.5, repeats: false) { [weak self] _ in self?.longFired = true; self?.sketchMenu(sk) }
            return
        }
        if eraser { pushUndo(); eraseAt(p); mode = .erase; setNeedsDisplay(); return }
        readTimer?.invalidate()
        cur = [CGPoint(x: p.x - g.paper.minX, y: p.y - g.paper.minY)]; curStart = t.timestamp
        mode = .ink
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let t = touches.first else { return }
        switch mode {
        case .ink:
            for c in event?.coalescedTouches(for: t) ?? [t] { let p = c.location(in: self); cur?.append(CGPoint(x: p.x - g.paper.minX, y: p.y - g.paper.minY)) }
            setNeedsDisplay()
        case .erase: eraseAt(t.location(in: self)); setNeedsDisplay()
        case .sketch: if hypot(t.location(in: self).x - down.x, t.location(in: self).y - down.y) > 10 { longTimer?.invalidate() }
        default: break
        }
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let t = touches.first else { return }
        let p = t.location(in: self)
        longTimer?.invalidate()
        let dy = p.y - down.y
        let tap = hypot(p.x - down.x, dy) < 12
        switch mode {
        case .two:
            let rest = (event?.touches(for: self) ?? []).filter { $0.phase != .ended && $0.phase != .cancelled }
            if rest.isEmpty {
                if abs(p.y - twoY) > g.paper.height * 0.08 { turn(p.y < twoY ? 1 : -1) }
                mode = .none
            }
            return
        case .swipe: if abs(dy) > g.paper.height * 0.05 { turn(dy < 0 ? 1 : -1) }
        case .sketch: if tap && !longFired, let s = touchSketch { flushPending(); openSketch?(s) }
        case .ink: finishStroke(duration: t.timestamp - curStart)
        case .erase: Notes.save()
        default: break
        }
        mode = .none; touchSketch = nil
        setNeedsDisplay()
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
        longTimer?.invalidate(); cur = nil; mode = .none; setNeedsDisplay()
    }

    // ---- pages
    func turn(_ d: Int) {
        flushPending()
        let to = pageNo + d
        if to < 0 { return }
        if to >= book.pages.count {
            if page.empty { say?("This is the last page: write something to start a new one"); return }
            book.pages.append(NotePage())
        }
        caretLine = -1
        book.current = to; Notes.save()
        UIView.transition(with: self, duration: 0.35, options: d > 0 ? .transitionCurlUp : .transitionCurlDown, animations: { self.setNeedsDisplay() })
        onChange?()
    }
    func goTo(_ b: NoteBook, _ idx: Int) {
        flushPending()
        if b !== book { Notes.select(b) }
        b.current = max(0, min(idx, b.pages.count - 1))
        caretLine = -1; Notes.save(); setNeedsDisplay(); onChange?()
    }
    var pageLabel: String { "\(book.name) · p. \(pageNo + 1) of \(book.pages.count)" }

    // ---- handwriting
    private func finishStroke(duration: TimeInterval) {
        guard let s = cur else { return }
        cur = nil
        var len: CGFloat = 0
        for i in 1..<max(1, s.count) { len += hypot(s[i].x - s[i - 1].x, s[i].y - s[i - 1].y) }
        if pending.isEmpty && len < 10 && duration < 0.35 { placeCaret(CGPoint(x: s[0].x + g.paper.minX, y: s[0].y + g.paper.minY)); return }
        if crossOut(s) { return }
        if isCheck(s) { writeCheck(s); return }
        if let b = box(s) { makeSketch(b); return }
        pending.append(s)
        readTimer?.invalidate()
        readTimer = Timer.scheduledTimer(withTimeInterval: 0.9, repeats: false) { [weak self] _ in self?.readPending() }
    }

    private func bounds(_ s: [CGPoint]) -> CGRect {
        var r = CGRect.null
        for p in s { r = r.union(CGRect(origin: p, size: .zero)) }
        return r
    }

    /// A line through typed words (or a scribble over them, or over ink not yet read) takes them out.
    private func crossOut(_ s: [CGPoint]) -> Bool {
        if s.count < 3 { return false }
        let b = bounds(s)
        var len: CGFloat = 0, turns = 0, lastDir = 0
        for k in 1..<s.count {
            let dx = s[k].x - s[k - 1].x
            len += hypot(dx, s[k].y - s[k - 1].y)
            let dir = dx > 1.5 ? 1 : dx < -1.5 ? -1 : 0
            if dir != 0 && lastDir != 0 && dir != lastDir { turns += 1 }
            if dir != 0 { lastDir = dir }
        }
        if b.width < 12 { return false }
        let straight = b.height <= g.lineH * 0.55 && len <= b.width * 1.35
        let scribble = turns >= 3 && len >= b.width * 2.2 && b.height <= g.lineH * 1.3
        if !straight && !scribble { return false }
        let cy = g.paper.minY + b.midY
        if cy < g.firstRule || cy >= g.bottom { return false }
        let line = g.lineAt(cy)
        let l0 = g.paper.minX + b.minX, l1 = g.paper.minX + b.maxX
        var hit = false
        if !page.sketches.contains(where: { $0.covers(line) }) {
            let text = Array(page.lines[line])
            var keep = "", i = 0, removed = false
            while i < text.count {
                let st = i
                while i < text.count && text[i] == " " { i += 1 }
                let ws = i
                while i < text.count && text[i] != " " { i += 1 }
                if ws >= i { keep += String(text[st..<i]); break }
                let x0 = g.textL + w(String(text), ws), x1 = g.textL + w(String(text), i)
                let cover = (min(x1, l1) - max(x0, l0)) / max(x1 - x0, 1)
                if cover >= 0.5 { removed = true } else { keep += String(text[st..<i]) }
            }
            if removed {
                pushUndo()
                var k = keep.replacingOccurrences(of: "(?<=\\S) {2,}", with: " ", options: .regularExpression)
                while k.hasSuffix(" ") { k.removeLast() }
                if !(text.first == " ") { while k.hasPrefix(" ") { k.removeFirst() } }
                page.lines[line] = k
                if caretPage == pageNo && caretLine == line { caretIdx = min(caretIdx, k.count) }
                hit = true
            }
        }
        if scribble {
            let before = pending.count
            pending.removeAll { p in
                let r = bounds(p)
                let ox = min(r.maxX, b.maxX) - max(r.minX, b.minX), oy = min(r.maxY, b.maxY) - max(r.minY, b.minY)
                return ox > r.width * 0.5 && oy > 0
            }
            if pending.count != before { hit = true }
        }
        if hit { Notes.save(); setNeedsDisplay() }
        return hit
    }

    /// A tick: a short dip down, then a longer straight rise to the right ending well above its start.
    private func isCheck(_ s: [CGPoint]) -> Bool {
        let n = s.count
        if n < 5 { return false }
        var low = 0
        for k in 1..<n where s[k].y > s[low].y { low = k }
        if low == 0 || low == n - 1 { return false }
        let st = s[0], lo = s[low], en = s[n - 1]
        let downL = hypot(lo.x - st.x, lo.y - st.y), up = hypot(en.x - lo.x, en.y - lo.y)
        let h = max(lo.y - min(st.y, en.y), 1)
        if h < g.lineH * 0.45 || h > g.lineH * 2.2 { return false }
        let b = bounds(s), gap = g.lineH * 0.8
        if pending.contains(where: { p in p.contains { $0.x > b.minX - gap && $0.x < b.maxX + gap && abs($0.y - lo.y) < g.lineH * 1.2 } }) { return false }
        if lo.y - st.y < h * 0.2 || lo.x - st.x < -h * 0.2 { return false }
        var dip: CGFloat = 0
        for k in 1...low { dip += hypot(s[k].x - s[k - 1].x, s[k].y - s[k - 1].y) }
        if dip > downL * 1.25 { return false }
        if up < downL * 1.5 || en.x - lo.x < h * 0.3 || lo.y - en.y < h * 0.75 { return false }
        if en.x - lo.x < (lo.y - en.y) * 0.577 { return false }
        if st.y - en.y < h * 0.45 { return false }
        var path: CGFloat = 0
        for k in (low + 1)..<n { path += hypot(s[k].x - s[k - 1].x, s[k].y - s[k - 1].y) }
        return path <= up * 1.18
    }

    private func writeCheck(_ s: [CGPoint]) {
        flushPending()
        let b = bounds(s)
        pushUndo()
        insert(pageNo, g.lineAt(g.paper.minY + b.midY), g.paper.minX + b.minX, "✓")
        Notes.save(); setNeedsDisplay()
    }

    /// If this stroke is a drawn box (closed, four corners, hugging its edges), its bounds on screen.
    private func box(_ s: [CGPoint]) -> CGRect? {
        let n = s.count
        if n < 12 { return nil }
        let b = bounds(s), m = min(b.width, b.height)
        if b.width < g.textW * 0.25 || b.height < g.lineH * 2.2 { return nil }
        if hypot(s[0].x - s[n - 1].x, s[0].y - s[n - 1].y) > m * 0.3 { return nil }
        var edge: CGFloat = 0
        var near = [false, false, false, false]
        for p in s {
            edge += min(min(p.x - b.minX, b.maxX - p.x), min(p.y - b.minY, b.maxY - p.y))
            if hypot(p.x - b.minX, p.y - b.minY) < m * 0.22 { near[0] = true }
            if hypot(p.x - b.maxX, p.y - b.minY) < m * 0.22 { near[1] = true }
            if hypot(p.x - b.minX, p.y - b.maxY) < m * 0.22 { near[2] = true }
            if hypot(p.x - b.maxX, p.y - b.maxY) < m * 0.22 { near[3] = true }
        }
        if edge / CGFloat(n) / m > 0.08 || near.contains(false) { return nil }
        return b.offsetBy(dx: g.paper.minX, dy: g.paper.minY)
    }

    private func makeSketch(_ b: CGRect) {
        let tall = b.height > b.width * 1.15
        let square = !tall && b.width < b.height * 1.15
        let ratio: CGFloat = tall ? 4.0 / 3.0 : square ? 1 : 0.75
        let line0 = g.lineAt(b.minY + g.lineH * 0.3)
        var wd = min(b.width, g.textW)
        var lines = max(3, Int(ceil(wd * ratio / g.lineH)))
        if line0 + lines > Notes.lines {
            lines = Notes.lines - line0
            if lines < 3 { say?("No room for a sketch here: draw the box higher up"); return }
        }
        wd = min(wd, (CGFloat(lines) * g.lineH - g.lineH * 0.24) / ratio)
        let wf = wd / g.textW
        var x = max(0, min(1, (b.minX - g.textL) / g.textW))
        if x + wf > 1 { x = 1 - wf }
        if page.sketches.contains(where: { line0 < $0.line + $0.lines && $0.line < line0 + lines }) { say?("That overlaps another sketch"); return }
        if (line0..<(line0 + lines)).contains(where: { !page.lines[$0].trimmingCharacters(in: .whitespaces).isEmpty }) { say?("Draw the box over empty lines"); return }
        pushUndo()
        page.sketches.append(NoteSketch(id: Notes.newId(), line: line0, x: x, w: wf, lines: lines, square: square, tall: tall))
        Notes.save(); setNeedsDisplay()
    }

    func flushPending() { if !pending.isEmpty { readTimer?.invalidate(); readPending() } }

    private func readPending() {
        if pending.isEmpty || reading { return }
        let strokes = pending
        var b = CGRect.null
        for s in strokes { b = b.union(bounds(s)) }
        let pageIdx = pageNo, target = page
        let line = g.lineAt(g.paper.minY + b.midY)
        let xAt = b.minX + g.paper.minX
        reading = true; setNeedsDisplay()
        Handwriting.recognize(strokes, lineH: g.lineH) { [weak self] text in
            guard let self else { return }
            self.reading = false
            let n = strokes.count
            self.pending.removeFirst(min(n, self.pending.count))
            if let t = text, !t.trimmingCharacters(in: .whitespaces).isEmpty, self.book.pages.indices.contains(pageIdx), self.book.pages[pageIdx] === target {
                self.pushUndo(); self.insert(pageIdx, line, xAt, t)
            } else if text == nil { self.say?("Couldn't read that: try writing a little bigger") }
            Notes.save(); self.setNeedsDisplay(); self.onChange?()
            if !self.pending.isEmpty {
                self.readTimer?.invalidate()
                self.readTimer = Timer.scheduledTimer(withTimeInterval: 0.4, repeats: false) { [weak self] _ in self?.readPending() }
            }
        }
    }

    /// Where on a line a word written at screen x goes: before the first word that starts after it.
    private func indexForX(_ s: String, _ x: CGFloat) -> Int {
        let a = Array(s)
        var i = 0
        while i < a.count {
            while i < a.count && a[i] == " " { i += 1 }
            if i >= a.count { break }
            if g.textL + w(s, i) > x { return i }
            while i < a.count && a[i] != " " { i += 1 }
        }
        return a.count
    }

    private func blank(_ s: String) -> Bool { s.trimmingCharacters(in: .whitespaces).isEmpty }

    private func insert(_ pageIdx: Int, _ line0: Int, _ x: CGFloat, _ raw: String) {
        let pg = book.pages[pageIdx]
        var line = line0
        if let sk = pg.sketches.first(where: { $0.covers(line) }) { line = sk.line + sk.lines }
        if line >= Notes.lines { say?("No room on this page there"); return }
        let s = pg.lines[line]
        let t = raw.trimmingCharacters(in: .whitespaces)
        guard let first = t.first else { return }
        let atCaret = caretPage == pageIdx && caretLine == line
        var idx = atCaret ? max(0, min(caretIdx, s.count)) : indexForX(s, x)
        var lead = ""
        if blank(s) && !atCaret {
            let sp = max(w(" "), 1)
            let n = max(0, min(40, Int((x - g.textL) / sp)))
            lead = String(repeating: " ", count: n < 3 ? 0 : n)
            idx = 0
        }
        let left = blank(s) ? lead : String(s.prefix(idx))
        let right = blank(s) ? "" : String(s.dropFirst(idx))
        let sepL = left.isEmpty || left.hasSuffix(" ") || ".,;:!?)'\"".contains(first) ? "" : " "
        let sepR = right.isEmpty || right.hasPrefix(" ") || ".,;:!?)".contains(right.first!) ? "" : " "
        pg.lines[line] = left + sepL + t + sepR + right
        caretPage = pageIdx; caretLine = line; caretIdx = (left + sepL + t).count
        reflow(pageIdx, line)
    }

    /// Words that run past the edge move down to the next free line (and on to the next page).
    private func reflow(_ pageIdx: Int, _ line0: Int) {
        let b = book
        var pi = pageIdx, li = line0
        for _ in 0..<400 {
            let pg = b.pages[pi], s = pg.lines[li], a = Array(s)
            if w(s) <= g.textW { return }
            var cut = a.count
            while cut > 0 && w(s, cut) > g.textW {
                if let sp = a[0..<cut].lastIndex(of: " "), sp > 0 { cut = sp } else { cut = 0 }
            }
            if cut <= 0 || blank(String(a[0..<cut])) { cut = a.count; while cut > 1 && w(s, cut) > g.textW { cut -= 1 } }
            var head = String(a[0..<cut]); while head.hasSuffix(" ") { head.removeLast() }
            let rawTail = String(a[cut...]); var tail = rawTail; while tail.hasPrefix(" ") { tail.removeFirst() }
            pg.lines[li] = head
            let moveCaret = caretPage == pi && caretLine == li && caretIdx > head.count
            let shift = cut + (rawTail.count - tail.count)
            var np = pi, nl = li + 1
            while true {
                if nl >= Notes.lines { np += 1; nl = 0; if np >= b.pages.count { b.pages.append(NotePage()) } }
                if !b.pages[np].sketches.contains(where: { $0.covers(nl) }) { break }
                nl += 1
            }
            let nxt = b.pages[np].lines[nl]
            b.pages[np].lines[nl] = blank(nxt) ? tail : tail + " " + nxt.trimmingCharacters(in: .whitespaces)
            if moveCaret { caretPage = np; caretLine = nl; caretIdx = max(0, min(caretIdx - shift, tail.count)) }
            pi = np; li = nl
        }
    }

    private func placeCaret(_ p: CGPoint) {
        let line = g.lineAt(p.y)
        if page.sketches.contains(where: { $0.covers(line) }) { return }
        let s = page.lines[line]
        var best = s.count, bd = CGFloat.greatestFiniteMagnitude
        for i in 0...s.count { let d = abs(g.textL + w(s, i) - p.x); if d < bd { bd = d; best = i } }
        caretPage = pageNo; caretLine = line; caretIdx = best
        setNeedsDisplay()
    }

    // ---- the eraser: whole words
    private func eraseAt(_ p: CGPoint) {
        let px = p.x - g.paper.minX, py = p.y - g.paper.minY
        pending.removeAll { s in s.contains { hypot($0.x - px, $0.y - py) < 14 } }
        if p.y < g.firstRule || p.y >= g.bottom { return }
        let line = g.lineAt(p.y)
        if page.sketches.contains(where: { $0.covers(line) }) { return }
        let s = page.lines[line], a = Array(s)
        var i = 0
        while i < a.count {
            while i < a.count && a[i] == " " { i += 1 }
            let st = i
            while i < a.count && a[i] != " " { i += 1 }
            if st >= i { break }
            let x0 = g.textL + w(s, st), x1 = g.textL + w(s, i)
            if p.x >= x0 - 4 && p.x <= x1 + 4 {
                var left = String(a[0..<st]); while left.hasSuffix(" ") { left.removeLast() }
                var right = String(a[i...]); while right.hasPrefix(" ") { right.removeFirst() }
                page.lines[line] = left.isEmpty ? right : right.isEmpty ? left : left + " " + right
                if caretPage == pageNo && caretLine == line { caretIdx = min(caretIdx, page.lines[line].count) }
                return
            }
        }
    }

    // ---- undo
    private func pushUndo() {
        undo.append((book.id, pageNo, page.snapshot()))
        if undo.count > 40 { undo.removeFirst() }
    }
    func undoLast() {
        guard let (bid, idx, snap) = undo.popLast() else { say?("Nothing to undo"); return }
        guard let b = Notes.books.first(where: { $0.id == bid }), b.pages.indices.contains(idx) else { return }
        let pg = b.pages[idx]
        pg.lines = snap.lines; pg.sketches = snap.sketches
        goTo(b, idx)
    }

    // ---- the keyboard, at the cursor
    override var canBecomeFirstResponder: Bool { true }
    var autocapitalizationType: UITextAutocapitalizationType = .sentences
    var hasText: Bool { true }

    func typeHere() {
        if caretPage != pageNo || caretLine < 0 {
            let last = (0..<Notes.lines).reversed().first { !blank(page.lines[$0]) } ?? -1
            var l = min(last + 1, Notes.lines - 1)
            if last >= 0 && w(page.lines[last]) < g.textW * 0.8 { l = last }
            while l < Notes.lines && page.sketches.contains(where: { $0.covers(l) }) { l += 1 }
            if l >= Notes.lines { say?("This page is full"); return }
            caretPage = pageNo; caretLine = l; caretIdx = page.lines[l].count
        }
        if isFirstResponder { resignFirstResponder() } else { becomeFirstResponder() }
        setNeedsDisplay(); onChange?()
    }

    private var lastTypeUndo = Date.distantPast
    private func pushUndoTyping() { if Date().timeIntervalSince(lastTypeUndo) > 1.5 { pushUndo() }; lastTypeUndo = Date() }

    func insertText(_ text: String) {
        if caretPage != pageNo || caretLine < 0 { return }
        pushUndoTyping()
        for ch in text {
            let s = page.lines[caretLine]
            let i = max(0, min(caretIdx, s.count))
            if ch == "\n" {
                var rest = String(s.dropFirst(i)); while rest.hasPrefix(" ") { rest.removeFirst() }
                var head = String(s.prefix(i)); while head.hasSuffix(" ") { head.removeLast() }
                var l = caretLine + 1
                while l < Notes.lines && page.sketches.contains(where: { $0.covers(l) }) { l += 1 }
                if l >= Notes.lines { break }
                page.lines[caretLine] = head
                page.lines[l] = blank(page.lines[l]) ? rest : (rest + " " + page.lines[l]).trimmingCharacters(in: .whitespaces)
                caretLine = l; caretIdx = 0
                reflow(pageNo, l)
            } else {
                page.lines[caretLine] = String(s.prefix(i)) + String(ch) + String(s.dropFirst(i))
                caretIdx = i + 1
                reflow(pageNo, caretLine)
            }
        }
        if caretPage != pageNo { goTo(book, caretPage) }
        Notes.save(); setNeedsDisplay()
    }

    func deleteBackward() {
        if caretPage != pageNo || caretLine < 0 { return }
        pushUndoTyping()
        let s = page.lines[caretLine]
        if caretIdx > 0 {
            let i = min(caretIdx, s.count)
            page.lines[caretLine] = String(s.prefix(i - 1)) + String(s.dropFirst(i)); caretIdx = i - 1
        } else {
            var l = caretLine - 1
            while l >= 0 && page.sketches.contains(where: { $0.covers(l) }) { l -= 1 }
            if l < 0 { return }
            var prev = page.lines[l]; while prev.hasSuffix(" ") { prev.removeLast() }
            page.lines[l] = prev.isEmpty ? s : blank(s) ? prev : prev + " " + s
            page.lines[caretLine] = ""
            caretLine = l; caretIdx = prev.count
            reflow(pageNo, l)
        }
        Notes.save(); setNeedsDisplay()
    }

    // ---- sketches
    private func sketchMenu(_ s: NoteSketch) {
        let a = UIAlertController(title: "Sketch", message: "Open it to draw, or take it off the page.", preferredStyle: .alert)
        a.addAction(UIAlertAction(title: "Open", style: .default) { _ in self.openSketch?(s) })
        a.addAction(UIAlertAction(title: "Remove", style: .destructive) { _ in
            self.pushUndo(); self.page.sketches.removeAll { $0 === s }; Notes.save(); self.setNeedsDisplay()
        })
        a.addAction(UIAlertAction(title: "Cancel", style: .cancel))
        present(a)
    }

    func present(_ vc: UIViewController) {
        if let pop = vc.popoverPresentationController { pop.sourceView = self; pop.sourceRect = CGRect(x: bounds.midX, y: bounds.midY, width: 1, height: 1) }
        var top = window?.rootViewController
        while let p = top?.presentedViewController { top = p }
        top?.present(vc, animated: true)
    }

    /// The sketch editor closed: its picture may have changed.
    func refresh() { setNeedsDisplay(); onChange?() }
    func clearCaret() { caretLine = -1; undo.removeAll(); setNeedsDisplay() }
}

// MARK: - Export: plain text, Markdown, or a PDF of the pages

enum NoteExport {
    private static func used(_ b: NoteBook) -> [(Int, NotePage)] { b.pages.enumerated().filter { !$0.element.empty }.map { ($0.offset, $0.element) } }
    static func text(_ b: NoteBook) -> String {
        var out = b.name + "\n\n"
        for (i, p) in used(b) {
            out += "— page \(i + 1) —\n"
            for (li, l) in p.lines.enumerated() {
                if let s = p.sketches.first(where: { $0.line == li }) { out += "[sketch \(s.id)]\n" }
                else if !p.sketches.contains(where: { $0.covers(li) }) { out += l.trimmingCharacters(in: .whitespaces) + "\n" }
            }
            out += "\n"
        }
        return out
    }
    static func markdown(_ b: NoteBook) -> String {
        var out = "# \(b.name)\n\n"
        for (i, p) in used(b) {
            out += "## Page \(i + 1)\n\n"
            for (li, l) in p.lines.enumerated() {
                if let s = p.sketches.first(where: { $0.line == li }) { out += "![sketch](sketch_\(s.id).png)\n\n" }
                else if !p.sketches.contains(where: { $0.covers(li) }) && !l.trimmingCharacters(in: .whitespaces).isEmpty { out += l.trimmingCharacters(in: .whitespaces) + "  \n" }
            }
            out += "\n"
        }
        return out
    }
    static func pdf(_ b: NoteBook) -> Data {
        let h: CGFloat = 540, size = CGSize(width: h * Notes.aspect, height: h)
        return UIGraphicsPDFRenderer(bounds: CGRect(origin: .zero, size: size)).pdfData { ctx in
            for (i, p) in used(b) {
                ctx.beginPage()
                PageArt.draw(ctx.cgContext, PageGeo(paper: CGRect(origin: .zero, size: size)), p, number: i + 1)
            }
            if used(b).isEmpty { ctx.beginPage() }
        }
    }
    /// Writes the export into Documents/Notebooks/Exports and returns the file.
    static func file(_ b: NoteBook, _ ext: String) -> URL? {
        let d = Notes.dir.appendingPathComponent("Exports", isDirectory: true)
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        let url = d.appendingPathComponent(ProjectStore.safe(b.name) + "." + ext)
        let data: Data
        switch ext {
        case "pdf": data = pdf(b)
        case "md": data = Data(markdown(b).utf8)
        default: data = Data(text(b).utf8)
        }
        do { try data.write(to: url, options: .atomic) } catch { return nil }
        return url
    }
}

// The sketch editor (the drawing board, with layers and frames) is in SketchBoard.swift.

// MARK: - The notebook screen

/// Choosing one picture from Photos (no permission needed: the picker runs outside the app).
final class PhotoPick: NSObject, PHPickerViewControllerDelegate {
    private static var live: PhotoPick?
    private let then: (UIImage) -> Void
    private init(_ then: @escaping (UIImage) -> Void) { self.then = then }
    static func choose(from pad: NotePadView, then: @escaping (UIImage) -> Void) {
        var c = PHPickerConfiguration(); c.filter = .images; c.selectionLimit = 1
        let p = PHPickerViewController(configuration: c)
        let me = PhotoPick(then); live = me
        p.delegate = me
        pad.present(p)
    }
    func picker(_ p: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
        p.dismiss(animated: true)
        guard let item = results.first?.itemProvider, item.canLoadObject(ofClass: UIImage.self) else { PhotoPick.live = nil; return }
        item.loadObject(ofClass: UIImage.self) { obj, _ in
            DispatchQueue.main.async {
                if let img = obj as? UIImage { self.then(img) }
                PhotoPick.live = nil
            }
        }
    }
}

private final class PadHolder: ObservableObject {
    let pad = NotePadView(frame: .zero)
    @Published var tick = 0
}

private struct PadView: UIViewRepresentable {
    let pad: NotePadView
    func makeUIView(context: Context) -> NotePadView { pad }
    func updateUIView(_ v: NotePadView, context: Context) {}
}

struct NotebookView: View {
    let close: () -> Void
    @StateObject private var h = PadHolder()
    @State private var share: URL?
    @State private var asking: Ask?

    private enum Ask: Identifiable { case newBook, rename, search; var id: Int { hashValue } }
    @State private var text = ""
    private var pad: NotePadView { h.pad }

    var body: some View {
        let _ = h.tick
        HStack(spacing: 6) {
            VStack(spacing: 6) {
                Key(title: "BOOKS", color: Look.accent(1)) { booksMenu() }
                Key(title: pad.isBookmarked ? "MARKED" : "MARK", color: Look.red, on: pad.isBookmarked) { marksMenu() }
                Key(title: "FIND", color: Look.yellow) { text = pad.highlight ?? ""; asking = .search }
                Key(title: "EXPORT", color: Look.purple) { exportMenu() }
                Key(title: "DRAW", color: Look.green) { drawMenu() }
                Spacer()
                Key(title: "CLOSE", color: Look.purple) { pad.flushPending(); pad.resignFirstResponder(); Notes.save(); close() }
            }
            .frame(width: 92)
            VStack(spacing: 2) {
                PadView(pad: pad)
                Text(pad.pageLabel).font(Look.body(12)).foregroundColor(Look.hi).lineLimit(1)
            }
            VStack(spacing: 6) {
                Key(title: pad.eraser ? "ERASER" : "PEN", color: pad.eraser ? Look.red : Look.green, on: pad.eraser) { pad.eraser.toggle() }
                Key(title: "TYPE", color: Look.accent(4), on: pad.isFirstResponder) { pad.typeHere() }
                Key(title: "UNDO", color: Look.purple) { pad.undoLast() }
                Spacer()
                Key(title: "▲ PAGE", color: Look.accent(2)) { pad.turn(-1) }
                Key(title: "PAGE ▼", color: Look.accent(2)) { pad.turn(1) }
            }
            .frame(width: 92)
        }
        .padding(8)
        .background(Color(red: 0.36, green: 0.24, blue: 0.16).ignoresSafeArea())
        .overlay(Toast())
        .onAppear {
            pad.onChange = { h.tick += 1 }
            pad.say = { StudioModel.shared.say($0) }
            pad.openSketch = { s in pad.present(SketchEditor(s) { pad.refresh() }) }
        }
        .alert(title(asking), isPresented: Binding(get: { asking != nil }, set: { if !$0 { asking = nil } })) {
            TextField("", text: $text)
            Button("OK") { answer() }
            Button("Cancel", role: .cancel) { asking = nil }
        }
        .sheet(item: Binding(get: { share.map { SongFile(url: $0) } }, set: { if $0 == nil { share = nil } })) { f in ShareSheet(items: [f.url]) }
    }

    private func title(_ a: Ask?) -> String {
        switch a {
        case .newBook: return "Name the new memo book"
        case .rename: return "Rename \"\(Notes.book.name)\""
        case .search: return "Search your notebooks"
        case nil: return ""
        }
    }

    private func answer() {
        let t = text.trimmingCharacters(in: .whitespaces)
        switch asking {
        case .newBook: Notes.create(t); pad.clearCaret()
        case .rename: if !t.isEmpty { Notes.book.name = t; Notes.save() }
        case .search: search(t)
        case nil: break
        }
        asking = nil; pad.refresh()
    }

    private func menu(_ title: String, _ items: [(String, UIAlertAction.Style, () -> Void)]) {
        let a = UIAlertController(title: title, message: nil, preferredStyle: .actionSheet)
        for (t, s, f) in items { a.addAction(UIAlertAction(title: t, style: s) { _ in f() }) }
        a.addAction(UIAlertAction(title: "Close", style: .cancel))
        pad.present(a)
    }

    /// New drawing boards and pictures, each in a sketch window on the page.
    private func drawMenu() {
        func board(_ sq: Bool, _ tl: Bool) { if let sk = pad.placeWindow(square: sq, tall: tl) { pad.present(SketchEditor(sk) { pad.refresh() }) } }
        menu("Drawing board", [
            ("New drawing: wide (4:3)", .default, { board(false, false) }),
            ("New drawing: square", .default, { board(true, false) }),
            ("New drawing: tall (3:4)", .default, { board(false, true) }),
            ("Insert a picture from Photos…", .default, {
                PhotoPick.choose(from: pad) { img in
                    let w = img.size.width, h = img.size.height
                    let tl = h > w * 1.15, sq = !tl && w < h * 1.15
                    if let sk = pad.placeWindow(square: sq, tall: tl) { pad.present(SketchEditor(sk, picture: img) { pad.refresh() }) }
                }
            }),
        ])
    }

    private func booksMenu() {
        pad.flushPending()
        var items: [(String, UIAlertAction.Style, () -> Void)] = Notes.books.map { b in
            ((b === Notes.book ? "● " : "") + b.name + "  (\(b.pages.filter { !$0.empty }.count) pages)", .default, { pad.goTo(b, b.current) })
        }
        items.append(("+ New memo book", .default, { text = "Memo \(Notes.books.count + 1)"; asking = .newBook }))
        items.append(("Rename \"\(Notes.book.name)\"", .default, { text = Notes.book.name; asking = .rename }))
        items.append(("Delete \"\(Notes.book.name)\"…", .destructive, {
            let a = UIAlertController(title: "Delete \"\(Notes.book.name)\"?", message: "Every page and sketch in it goes. This can't be undone.", preferredStyle: .alert)
            a.addAction(UIAlertAction(title: "Keep it", style: .cancel))
            a.addAction(UIAlertAction(title: "Delete", style: .destructive) { _ in Notes.delete(Notes.book); pad.clearCaret(); pad.refresh() })
            pad.present(a)
        }))
        menu("Memo books", items)
    }

    private func snippet(_ p: NotePage) -> String {
        if let l = p.lines.first(where: { !$0.trimmingCharacters(in: .whitespaces).isEmpty }) { return String(l.trimmingCharacters(in: .whitespaces).prefix(28)) }
        return p.sketches.isEmpty ? "(empty)" : "(sketch)"
    }

    private func marksMenu() {
        let b = Notes.book!, here = b.page.id, no = b.current + 1
        var items: [(String, UIAlertAction.Style, () -> Void)] = []
        if b.bookmarks.contains(here) { items.append(("Remove the bookmark from page \(no)", .destructive, { b.bookmarks.removeAll { $0 == here }; Notes.save(); pad.refresh() })) }
        else { items.append(("Bookmark page \(no)", .default, { b.bookmarks.append(here); Notes.save(); pad.refresh() })) }
        for i in b.bookmarks.compactMap({ id in b.pages.firstIndex { $0.id == id } }).sorted() {
            items.append(("p. \(i + 1)   " + snippet(b.pages[i]), .default, { pad.goTo(b, i) }))
        }
        menu("Bookmarks", items)
    }

    private func search(_ term: String) {
        if term.isEmpty { pad.highlight = nil; pad.refresh(); return }
        var hits: [(NoteBook, Int, String)] = []
        for b in Notes.books {
            for (i, p) in b.pages.enumerated() {
                if let l = p.lines.first(where: { $0.range(of: term, options: .caseInsensitive) != nil }) { hits.append((b, i, l.trimmingCharacters(in: .whitespaces))) }
            }
        }
        if hits.isEmpty { StudioModel.shared.say("No \"\(term)\" in any memo book"); return }
        menu("\"\(term)\": \(hits.count) page" + (hits.count > 1 ? "s" : ""), hits.map { b, i, l in
            ("\(b.name) · p.\(i + 1): " + String(l.prefix(30)), .default, { pad.goTo(b, i); pad.highlight = term; pad.refresh() })
        })
    }

    private func exportMenu() {
        pad.flushPending()
        let b = Notes.book!
        let go: (String) -> Void = { ext in
            if let u = NoteExport.file(b, ext) { share = u } else { StudioModel.shared.say("Couldn't save the file") }
        }
        menu("Export \"\(b.name)\" as", [("PDF (the pages as they look)", .default, { go("pdf") }),
                                          ("Markdown", .default, { go("md") }),
                                          ("Plain text", .default, { go("txt") })])
    }
}

extension NotePadView {
    var isBookmarked: Bool { Notes.book.bookmarks.contains(Notes.book.page.id) }
}
