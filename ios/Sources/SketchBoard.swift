import SwiftUI
import UIKit
import PencilKit
import PhotosUI
import ImageIO
import UniformTypeIdentifiers
import AVFoundation

// The notebook's drawing board: a sketch window opens here. It draws with PencilKit (pens, pencil,
// marker, eraser, ruler and the lasso, which selects strokes to move, turn, resize, copy or delete),
// on three layers: a picture from Photos at the bottom, a still drawing that shows on every frame,
// and the frames themselves. Frame-by-frame animation has onion skin (the frame before in red, the
// one after in green), playback, and a speed from 4 to 30 frames a second. It exports as a GIF, an
// MP4 video, numbered PNG frames or a sprite sheet. An animation plays on the notebook page.
//
// Kept next to the sketch's picture in Documents/Notebooks: sketch_<id>.anim.json (frames, speed,
// the canvas width they were drawn at), sketch_<id>_bg.jpg (the picture) and sketch_<id>_strip.png
// (the small frames the page plays). sketch_<id>.drawing stays the first frame, as before.

// MARK: - Storage

final class SketchAnim {
    var frames: [PKDrawing] = [PKDrawing()]
    var still = PKDrawing()
    var fps = 12
    var onion = true
    var width: CGFloat = 0          // the canvas width the drawings are in (0: not known yet)

    static func url(_ id: String) -> URL { Notes.dir.appendingPathComponent("sketch_\(id).anim.json") }
    static func bgURL(_ id: String) -> URL { Notes.dir.appendingPathComponent("sketch_\(id)_bg.jpg") }
    static func stripURL(_ id: String) -> URL { Notes.dir.appendingPathComponent("sketch_\(id)_strip.png") }

    static func load(_ id: String) -> SketchAnim {
        let a = SketchAnim()
        if let d = try? Data(contentsOf: url(id)), let o = (try? JSONSerialization.jsonObject(with: d)) as? [String: Any] {
            let fs: [PKDrawing] = ((o["frames"] as? [String]) ?? []).compactMap { s in Data(base64Encoded: s).flatMap { try? PKDrawing(data: $0) } }
            if !fs.isEmpty { a.frames = fs }
            if let s = o["still"] as? String, let d2 = Data(base64Encoded: s), let dr = try? PKDrawing(data: d2) { a.still = dr }
            a.fps = (o["fps"] as? NSNumber)?.intValue ?? 12
            a.onion = (o["onion"] as? Bool) ?? true
            a.width = CGFloat((o["w"] as? NSNumber)?.doubleValue ?? 0)
        } else if let d = try? Data(contentsOf: Notes.drawingURL(id)), let dr = try? PKDrawing(data: d) {
            a.frames = [dr]     // a sketch from before the board had frames
        }
        return a
    }

    func save(_ id: String) {
        let o: [String: Any] = ["frames": frames.map { $0.dataRepresentation().base64EncodedString() },
                                "still": still.dataRepresentation().base64EncodedString(),
                                "fps": fps, "onion": onion, "w": Double(width)]
        if let d = try? JSONSerialization.data(withJSONObject: o) { try? d.write(to: SketchAnim.url(id), options: .atomic) }
        try? frames[0].dataRepresentation().write(to: Notes.drawingURL(id))
    }

    /// Frame `i` as a picture `size` points across, on white, over the picture and the still layer.
    func render(_ i: Int, size: CGSize, scale: CGFloat, bg: UIImage?, white: Bool = true) -> UIImage {
        let fmt = UIGraphicsImageRendererFormat(); fmt.scale = scale; fmt.opaque = white
        let k = width > 0 ? size.width / width : 1
        let r = CGRect(origin: .zero, size: size)
        let src = CGRect(x: 0, y: 0, width: size.width / k, height: size.height / k)
        return UIGraphicsImageRenderer(size: size, format: fmt).image { ctx in
            if white { UIColor.white.setFill(); ctx.fill(r) }
            if let b = bg { b.draw(in: SketchAnim.fit(b.size, in: r)) }
            still.image(from: src, scale: scale * k).draw(in: r)
            frames[max(0, min(frames.count - 1, i))].image(from: src, scale: scale * k).draw(in: r)
        }
    }

    static func fit(_ s: CGSize, in r: CGRect) -> CGRect {
        let k = min(r.width / max(1, s.width), r.height / max(1, s.height))
        let w = s.width * k, h = s.height * k
        return CGRect(x: r.midX - w / 2, y: r.midY - h / 2, width: w, height: h)
    }
}

/// The small frames a page plays (cached), from the strip saved with the sketch.
enum PageAnims {
    private static var cache: [String: ([UIImage], Double)] = [:]
    private static var none = Set<String>()
    static func get(_ id: String) -> ([UIImage], Double)? {
        if let c = cache[id] { return c }
        if none.contains(id) { return nil }
        guard let strip = UIImage(contentsOfFile: SketchAnim.stripURL(id).path)?.cgImage,
              let d = try? Data(contentsOf: SketchAnim.url(id)), let o = (try? JSONSerialization.jsonObject(with: d)) as? [String: Any],
              let n = (o["page"] as? NSNumber)?.intValue, n > 1 else { none.insert(id); return nil }
        let fw = strip.width / n
        let imgs: [UIImage] = (0..<n).compactMap { i in strip.cropping(to: CGRect(x: i * fw, y: 0, width: fw, height: strip.height)).map { UIImage(cgImage: $0) } }
        let fps = (o["pageFps"] as? NSNumber)?.doubleValue ?? 12
        cache[id] = (imgs, fps)
        return cache[id]
    }
    static func forget(_ id: String) { cache[id] = nil; none.remove(id) }
    static func remove(_ id: String) {
        forget(id)
        for u in [SketchAnim.url(id), SketchAnim.bgURL(id), SketchAnim.stripURL(id)] { try? FileManager.default.removeItem(at: u) }
    }
    /// The frame to show now, if the sketch is an animation.
    static func frameNow(_ id: String) -> UIImage? {
        guard let a = get(id), !a.0.isEmpty else { return nil }
        return a.0[Int(Date().timeIntervalSinceReferenceDate * a.1) % a.0.count]
    }
}

// MARK: - The board

final class SketchEditor: UIViewController, PKCanvasViewDelegate, PKToolPickerObserver, PHPickerViewControllerDelegate {
    private let sketch: NoteSketch
    private let done: () -> Void
    private let anim: SketchAnim
    private var cur = 0
    private var onStill = false
    private var bg: UIImage?

    private let paper = UIView()
    private let bgView = UIImageView()
    private let stillCanvas = PKCanvasView()
    private let onionView = UIImageView()
    private let canvas = PKCanvasView()
    private let player = UIImageView()
    private let tools = PKToolPicker()
    private let left = UIStackView(), right = UIStackView()
    private let leftScroll = UIScrollView(), rightScroll = UIScrollView()
    private let counter = UILabel()
    private var playBtn: UIButton!, onionBtn: UIButton!, layerBtn: UIButton!, moreBtn: UIButton!
    private var playTimer: Timer?
    private var obscured: CGFloat = 0

    init(_ s: NoteSketch, done: @escaping () -> Void) {
        sketch = s; self.done = done
        anim = SketchAnim.load(s.id)
        bg = UIImage(contentsOfFile: SketchAnim.bgURL(s.id).path)
        super.init(nibName: nil, bundle: nil)
        modalPresentationStyle = .fullScreen
    }
    /// A new board that starts with a picture from Photos under the drawing.
    convenience init(_ s: NoteSketch, picture: UIImage, done: @escaping () -> Void) {
        self.init(s, done: done)
        setPicture(picture)
    }
    required init?(coder: NSCoder) { fatalError() }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = UIColor(red: 0.16, green: 0.12, blue: 0.1, alpha: 1)
        paper.backgroundColor = .white
        paper.clipsToBounds = true
        view.addSubview(paper)
        bgView.contentMode = .scaleAspectFit
        bgView.image = bg
        onionView.contentMode = .scaleToFill
        onionView.isUserInteractionEnabled = false
        player.contentMode = .scaleToFill
        player.isHidden = true
        player.backgroundColor = .white
        for c in [stillCanvas, canvas] {
            c.backgroundColor = .clear; c.isOpaque = false
            c.drawingPolicy = .anyInput
            c.tool = PKInkingTool(.pen, color: PageArt.ink, width: 4)
            c.delegate = self
        }
        stillCanvas.drawing = anim.still
        canvas.drawing = anim.frames[0]
        for v in [bgView, stillCanvas, onionView, canvas, player] as [UIView] { paper.addSubview(v) }

        // frames, on the left
        left.axis = .vertical; left.spacing = 6; left.alignment = .fill
        counter.textColor = .white; counter.font = .monospacedDigitSystemFont(ofSize: 13, weight: .bold); counter.textAlignment = .center
        left.addArrangedSubview(counter)
        let row1 = UIStackView(arrangedSubviews: [button("◀", #selector(prevFrame)), button("▶", #selector(nextFrame))])
        row1.distribution = .fillEqually; row1.spacing = 4
        left.addArrangedSubview(row1)
        left.addArrangedSubview(button("+ Frame", #selector(addFrame)))
        left.addArrangedSubview(button("Copy frame", #selector(dupFrame)))
        left.addArrangedSubview(button("Delete", #selector(deleteFrame)))
        playBtn = button("▶ Play", #selector(togglePlay)); left.addArrangedSubview(playBtn)
        onionBtn = button("Onion", #selector(toggleOnion)); left.addArrangedSubview(onionBtn)
        leftScroll.addSubview(left); view.addSubview(leftScroll)

        // the drawing, on the right
        right.axis = .vertical; right.spacing = 6; right.alignment = .fill
        right.addArrangedSubview(button("Done", #selector(finish), bold: true))
        right.addArrangedSubview(button("Undo", #selector(undoIt)))
        right.addArrangedSubview(button("Redo", #selector(redoIt)))
        layerBtn = button("Frames", #selector(toggleLayer)); right.addArrangedSubview(layerBtn)
        moreBtn = UIButton(type: .system)
        style(moreBtn, "More…", bold: false)
        moreBtn.showsMenuAsPrimaryAction = true
        right.addArrangedSubview(moreBtn)
        rightScroll.addSubview(right); view.addSubview(rightScroll)
        refreshMenu()
        showFrame()
    }

    private func style(_ b: UIButton, _ t: String, bold: Bool) {
        b.setTitle(t, for: .normal)
        b.titleLabel?.font = bold ? .boldSystemFont(ofSize: 15) : .systemFont(ofSize: 14, weight: .medium)
        b.titleLabel?.adjustsFontSizeToFitWidth = true
        b.tintColor = .white
        b.backgroundColor = UIColor(white: 1, alpha: 0.12)
        b.layer.cornerRadius = 6
        b.heightAnchor.constraint(equalToConstant: 34).isActive = true
    }
    private func button(_ t: String, _ sel: Selector, bold: Bool = false) -> UIButton {
        let b = UIButton(type: .system)
        style(b, t, bold: bold)
        b.addTarget(self, action: sel, for: .touchUpInside)
        return b
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        tools.addObserver(self)
        activate()
    }

    /// The layer being drawn on takes the touches and the tool picker; the other one lets them through.
    private func activate() {
        let on = onStill ? stillCanvas : canvas, off = onStill ? canvas : stillCanvas
        tools.removeObserver(off); off.isUserInteractionEnabled = false
        on.isUserInteractionEnabled = true
        tools.addObserver(on)
        tools.setVisible(true, forFirstResponder: on)
        on.becomeFirstResponder()
        layerBtn.setTitle(onStill ? "Layer: Still" : "Layer: Frames", for: .normal)
        canvas.alpha = onStill ? 0.35 : 1
        onionView.isHidden = onStill || !anim.onion
    }

    func toolPickerFramesObscuredDidChange(_ toolPicker: PKToolPicker) {
        let h = toolPicker.frameObscured(in: view).isNull ? 0 : max(0, view.bounds.maxY - toolPicker.frameObscured(in: view).minY)
        if abs(h - obscured) > 1 { obscured = h; view.setNeedsLayout() }
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        let safe = view.bounds.inset(by: view.safeAreaInsets).insetBy(dx: 6, dy: 6)
        let colW: CGFloat = 92
        leftScroll.frame = CGRect(x: safe.minX, y: safe.minY, width: colW, height: safe.height)
        rightScroll.frame = CGRect(x: safe.maxX - colW, y: safe.minY, width: colW, height: safe.height)
        for (s, st) in [(leftScroll, left), (rightScroll, right)] {
            let h = st.systemLayoutSizeFitting(CGSize(width: colW, height: 0), withHorizontalFittingPriority: .required, verticalFittingPriority: .fittingSizeLevel).height
            st.frame = CGRect(x: 0, y: 0, width: colW, height: h)
            s.contentSize = CGSize(width: colW, height: h)
        }
        let bottom = min(safe.maxY, view.bounds.maxY - obscured - 4)
        let area = CGRect(x: safe.minX + colW + 6, y: safe.minY, width: safe.width - 2 * colW - 12, height: max(80, bottom - safe.minY))
        // the window's shape: height = width × ratio
        var w = area.width, h = w * sketch.ratio
        if h > area.height { h = area.height; w = h / sketch.ratio }
        let frame = CGRect(x: area.midX - w / 2, y: area.midY - h / 2, width: w, height: h)
        if paper.frame.size != frame.size {
            // the drawings keep their place in the window whatever size it's shown at
            if anim.width > 0 && abs(anim.width - w) > 0.5 {
                commit()
                let k = w / anim.width
                let t = CGAffineTransform(scaleX: k, y: k)
                anim.frames = anim.frames.map { $0.transformed(using: t) }
                anim.still = anim.still.transformed(using: t)
                canvas.drawing = anim.frames[cur]; stillCanvas.drawing = anim.still
            }
            anim.width = w
        }
        paper.frame = frame
        let inner = CGRect(origin: .zero, size: frame.size)
        for v in [bgView, stillCanvas, onionView, canvas, player] as [UIView] { v.frame = inner }
        updateOnion()
    }

    // ---- frames

    /// Keeps what's on the canvases in the document.
    private func commit() {
        anim.frames[cur] = canvas.drawing
        anim.still = stillCanvas.drawing
    }
    private func showFrame() {
        canvas.drawing = anim.frames[cur]
        canvas.undoManager?.removeAllActions()
        counter.text = "\(cur + 1) / \(anim.frames.count)"
        onionBtn?.setTitle(anim.onion ? "Onion: on" : "Onion: off", for: .normal)
        updateOnion()
    }
    private func updateOnion() {
        guard anim.onion, !onStill, anim.frames.count > 1, paper.bounds.width > 0 else { onionView.image = nil; return }
        let r = paper.bounds
        let fmt = UIGraphicsImageRendererFormat(); fmt.scale = traitCollection.displayScale; fmt.opaque = false
        onionView.image = UIGraphicsImageRenderer(size: r.size, format: fmt).image { ctx in
            func ghost(_ i: Int, _ color: UIColor, _ alpha: CGFloat) {
                guard i >= 0 && i < anim.frames.count && i != cur else { return }
                let img = anim.frames[i].image(from: r, scale: fmt.scale)
                let tinted = UIGraphicsImageRenderer(size: r.size, format: fmt).image { c2 in
                    img.draw(in: r)
                    color.setFill(); c2.cgContext.setBlendMode(.sourceAtop); c2.fill(r)
                }
                tinted.draw(in: r, blendMode: .normal, alpha: alpha)
            }
            ghost(cur + 1, .systemGreen, 0.25)
            ghost(cur - 1, .systemRed, 0.35)
        }
        onionView.isHidden = onStill
    }
    private func go(_ i: Int) {
        commit()
        cur = (i + anim.frames.count) % anim.frames.count
        showFrame()
    }
    @objc private func prevFrame() { go(cur - 1) }
    @objc private func nextFrame() { go(cur + 1) }
    @objc private func addFrame() { commit(); anim.frames.insert(PKDrawing(), at: cur + 1); go(cur + 1); toLayer(false) }
    @objc private func dupFrame() { commit(); anim.frames.insert(anim.frames[cur], at: cur + 1); go(cur + 1); toLayer(false) }
    @objc private func deleteFrame() {
        commit()
        if anim.frames.count == 1 { anim.frames[0] = PKDrawing(); showFrame(); return }
        let a = UIAlertController(title: "Delete frame \(cur + 1)?", message: nil, preferredStyle: .alert)
        a.addAction(UIAlertAction(title: "Keep it", style: .cancel))
        a.addAction(UIAlertAction(title: "Delete", style: .destructive) { _ in
            self.anim.frames.remove(at: self.cur)
            self.cur = min(self.cur, self.anim.frames.count - 1)
            self.showFrame()
        })
        present(a, animated: true)
    }
    @objc private func toggleOnion() { anim.onion.toggle(); showFrame() }
    private func toLayer(_ still: Bool) { if onStill != still { onStill = still; activate() } }
    @objc private func toggleLayer() { commit(); onStill.toggle(); activate(); updateOnion() }

    // ---- playback
    @objc private func togglePlay() {
        if playTimer != nil { stopPlay(); return }
        commit()
        guard anim.frames.count > 1 else { toast("Add a frame (+ Frame) to make it move"); return }
        let size = paper.bounds.size
        let imgs = (0..<anim.frames.count).map { anim.render($0, size: size, scale: traitCollection.displayScale, bg: bg) }
        var i = cur
        player.image = imgs[i]; player.isHidden = false
        playBtn.setTitle("■ Stop", for: .normal)
        tools.setVisible(false, forFirstResponder: onStill ? stillCanvas : canvas)
        playTimer = Timer.scheduledTimer(withTimeInterval: 1.0 / Double(anim.fps), repeats: true) { [weak self] _ in
            i = (i + 1) % imgs.count
            self?.player.image = imgs[i]
        }
    }
    private func stopPlay() {
        playTimer?.invalidate(); playTimer = nil
        player.isHidden = true; player.image = nil
        playBtn.setTitle("▶ Play", for: .normal)
        activate()
    }

    // ---- the menu: picture, speed, clear, export
    private func refreshMenu() {
        let speeds = [4, 6, 8, 10, 12, 15, 24, 30].map { f in
            UIAction(title: "\(f) frames a second", state: anim.fps == f ? .on : .off) { [weak self] _ in self?.anim.fps = f; self?.refreshMenu() }
        }
        var pic: [UIMenuElement] = [UIAction(title: bg == nil ? "Put a picture underneath…" : "Change the picture…", image: UIImage(systemName: "photo")) { [weak self] _ in self?.choosePicture() }]
        if bg != nil { pic.append(UIAction(title: "Take the picture away", image: UIImage(systemName: "photo.badge.minus"), attributes: .destructive) { [weak self] _ in self?.setPicture(nil) }) }
        let export = [("GIF (plays anywhere)", "gif"), ("MP4 video", "mp4"), ("PNG frames, numbered", "png"), ("Sprite sheet (one PNG, a grid of frames)", "sheet")].map { t, k in
            UIAction(title: t) { [weak self] _ in self?.export(k) }
        }
        moreBtn.menu = UIMenu(children: [
            UIMenu(title: "Picture", options: .displayInline, children: pic),
            UIMenu(title: "Speed: \(anim.fps) fps", image: UIImage(systemName: "speedometer"), children: speeds),
            UIMenu(title: "Clear", image: UIImage(systemName: "trash"), children: [
                UIAction(title: "Clear this frame", attributes: .destructive) { [weak self] _ in self?.canvas.drawing = PKDrawing() },
                UIAction(title: "Clear the still layer", attributes: .destructive) { [weak self] _ in self?.stillCanvas.drawing = PKDrawing() },
            ]),
            UIMenu(title: "Export", image: UIImage(systemName: "square.and.arrow.up"), children: export),
            UIAction(title: "How it works", image: UIImage(systemName: "questionmark.circle")) { [weak self] _ in self?.help() },
        ])
    }

    private func help() {
        let a = UIAlertController(title: "The drawing board", message: """
        Draw with the tools at the bottom. The lasso picks up strokes: drag them to move, or tap the selection to copy, duplicate or delete them; pinch to resize and turn.

        Layers: the picture from Photos sits at the bottom, then the Still layer (drawn once, on every frame), then the frames. "Layer" switches which one you draw on.

        Animation: + Frame adds a blank frame after this one; Copy frame starts the next from this one. Onion skin shows the frame before in red and the one after in green. Play shows it moving; More… sets the speed and exports it.
        """, preferredStyle: .alert)
        a.addAction(UIAlertAction(title: "OK", style: .default))
        present(a, animated: true)
    }

    private func choosePicture() {
        var c = PHPickerConfiguration(); c.filter = .images; c.selectionLimit = 1
        let p = PHPickerViewController(configuration: c)
        p.delegate = self
        present(p, animated: true)
    }
    func picker(_ p: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
        p.dismiss(animated: true)
        guard let item = results.first?.itemProvider, item.canLoadObject(ofClass: UIImage.self) else { return }
        item.loadObject(ofClass: UIImage.self) { [weak self] obj, _ in
            guard let img = obj as? UIImage else { return }
            DispatchQueue.main.async { self?.setPicture(img) }
        }
    }
    /// The picture under the drawing, kept at most 2400 px across.
    fileprivate func setPicture(_ img: UIImage?) {
        if let img = img {
            let k = min(1, 2400 / max(img.size.width * img.scale, img.size.height * img.scale))
            let sz = CGSize(width: img.size.width * img.scale * k, height: img.size.height * img.scale * k)
            let fmt = UIGraphicsImageRendererFormat(); fmt.scale = 1
            let small = UIGraphicsImageRenderer(size: sz, format: fmt).image { _ in img.draw(in: CGRect(origin: .zero, size: sz)) }
            bg = small
            try? small.jpegData(compressionQuality: 0.88)?.write(to: SketchAnim.bgURL(sketch.id))
        } else {
            bg = nil
            try? FileManager.default.removeItem(at: SketchAnim.bgURL(sketch.id))
        }
        if isViewLoaded { bgView.image = bg; refreshMenu() }
    }

    // ---- export
    private func exportSize() -> CGSize {
        // 1080 across for a wide window; even numbers, for video
        let w: CGFloat = sketch.tall ? 810 : 1080
        var h = (w * sketch.ratio).rounded()
        if Int(h) % 2 == 1 { h += 1 }
        return CGSize(width: w, height: h)
    }
    private func export(_ kind: String) {
        commit()
        let size = exportSize()
        let n = anim.frames.count, fps = anim.fps
        // rendered at the window's own width, then sized for the file
        let k = size.width / max(1, paper.bounds.width)
        let frames = (0..<n).map { anim.render($0, size: paper.bounds.size, scale: k, bg: bg) }
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("Sketch-\(sketch.id)", isDirectory: true)
        try? FileManager.default.removeItem(at: dir)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        toast("Making it…")
        DispatchQueue.global(qos: .userInitiated).async {
            var urls: [URL] = []
            switch kind {
            case "gif": if let u = SketchExport.gif(frames, fps: fps, to: dir.appendingPathComponent("Sketch.gif")) { urls = [u] }
            case "mp4": if let u = SketchExport.mp4(frames, fps: fps, size: size, to: dir.appendingPathComponent("Sketch.mp4")) { urls = [u] }
            case "png":
                for (i, f) in frames.enumerated() {
                    let u = dir.appendingPathComponent(String(format: "Sketch_%03d.png", i + 1))
                    if (try? f.pngData()?.write(to: u)) != nil { urls.append(u) }
                }
            default: if let u = SketchExport.sheet(frames, to: dir.appendingPathComponent("Sketch sheet \(n) frames.png")) { urls = [u] }
            }
            DispatchQueue.main.async {
                if urls.isEmpty { self.toast("Couldn't make that file"); return }
                let s = UIActivityViewController(activityItems: urls, applicationActivities: nil)
                if let pop = s.popoverPresentationController { pop.sourceView = self.moreBtn; pop.sourceRect = self.moreBtn.bounds }
                self.present(s, animated: true)
            }
        }
    }

    private func toast(_ t: String) {
        let l = UILabel()
        l.text = "  \(t)  "; l.textColor = .white; l.font = .boldSystemFont(ofSize: 14)
        l.backgroundColor = UIColor(white: 0, alpha: 0.75); l.layer.cornerRadius = 8; l.clipsToBounds = true
        l.sizeToFit(); l.frame.size.height = 34
        l.center = CGPoint(x: view.bounds.midX, y: view.safeAreaInsets.top + 30)
        view.addSubview(l)
        UIView.animate(withDuration: 0.4, delay: 1.6, options: []) { l.alpha = 0 } completion: { _ in l.removeFromSuperview() }
    }

    // ---- editing
    @objc private func undoIt() { (onStill ? stillCanvas : canvas).undoManager?.undo() }
    @objc private func redoIt() { (onStill ? stillCanvas : canvas).undoManager?.redo() }

    @objc private func finish() {
        if playTimer != nil { stopPlay() }
        commit()
        let size = paper.bounds.size
        let img = anim.render(0, size: size, scale: 2, bg: bg)
        anim.save(sketch.id)
        Notes.saveSketch(sketch.id, drawing: anim.frames[0], picture: img)
        savePageStrip(size)
        tools.setVisible(false, forFirstResponder: onStill ? stillCanvas : canvas)
        dismiss(animated: true) { self.done() }
    }

    /// The small frames the notebook page plays: a strip of at most 96, 240 px across each.
    private func savePageStrip(_ size: CGSize) {
        PageAnims.forget(sketch.id)
        guard anim.frames.count > 1, size.width > 0 else { try? FileManager.default.removeItem(at: SketchAnim.stripURL(sketch.id)); return }
        let step = (anim.frames.count + 95) / 96
        let idx = Array(stride(from: 0, to: anim.frames.count, by: step))
        let pw: CGFloat = 240, ph = (pw * size.height / size.width).rounded()
        let fmt = UIGraphicsImageRendererFormat(); fmt.scale = 1; fmt.opaque = true
        let k = pw / size.width
        let strip = UIGraphicsImageRenderer(size: CGSize(width: pw * CGFloat(idx.count), height: ph), format: fmt).image { _ in
            for (j, i) in idx.enumerated() {
                anim.render(i, size: size, scale: k, bg: bg).draw(in: CGRect(x: CGFloat(j) * pw, y: 0, width: pw, height: ph))
            }
        }
        try? strip.pngData()?.write(to: SketchAnim.stripURL(sketch.id))
        // the page's frame count and speed go with the drawing
        if let d = try? Data(contentsOf: SketchAnim.url(sketch.id)), var o = (try? JSONSerialization.jsonObject(with: d)) as? [String: Any] {
            o["page"] = idx.count; o["pageFps"] = Double(anim.fps) / Double(step)
            if let d2 = try? JSONSerialization.data(withJSONObject: o) { try? d2.write(to: SketchAnim.url(sketch.id), options: .atomic) }
        }
    }

    func canvasViewDrawingDidChange(_ c: PKCanvasView) {}
}

// MARK: - Files out

enum SketchExport {
    static func gif(_ frames: [UIImage], fps: Int, to url: URL) -> URL? {
        guard let d = CGImageDestinationCreateWithURL(url as CFURL, UTType.gif.identifier as CFString, frames.count, nil) else { return nil }
        CGImageDestinationSetProperties(d, [kCGImagePropertyGIFDictionary as String: [kCGImagePropertyGIFLoopCount as String: 0]] as CFDictionary)
        let props = [kCGImagePropertyGIFDictionary as String: [kCGImagePropertyGIFDelayTime as String: 1.0 / Double(fps), kCGImagePropertyGIFUnclampedDelayTime as String: 1.0 / Double(fps)]] as CFDictionary
        for f in frames { if let cg = f.cgImage { CGImageDestinationAddImage(d, cg, props) } }
        return CGImageDestinationFinalize(d) ? url : nil
    }

    static func sheet(_ frames: [UIImage], to url: URL) -> URL? {
        guard let first = frames.first else { return nil }
        let cols = Int(ceil(sqrt(Double(frames.count)))), rows = (frames.count + cols - 1) / cols
        let fw = first.size.width * first.scale, fh = first.size.height * first.scale
        let fmt = UIGraphicsImageRendererFormat(); fmt.scale = 1
        let img = UIGraphicsImageRenderer(size: CGSize(width: fw * CGFloat(cols), height: fh * CGFloat(rows)), format: fmt).image { _ in
            for (i, f) in frames.enumerated() { f.draw(in: CGRect(x: CGFloat(i % cols) * fw, y: CGFloat(i / cols) * fh, width: fw, height: fh)) }
        }
        return (try? img.pngData()?.write(to: url)) != nil ? url : nil
    }

    static func mp4(_ frames: [UIImage], fps: Int, size: CGSize, to url: URL) -> URL? {
        try? FileManager.default.removeItem(at: url)
        guard let w = try? AVAssetWriter(outputURL: url, fileType: .mp4) else { return nil }
        let width = Int(size.width), height = Int(size.height)
        let input = AVAssetWriterInput(mediaType: .video, outputSettings: [AVVideoCodecKey: AVVideoCodecType.h264, AVVideoWidthKey: width, AVVideoHeightKey: height])
        input.expectsMediaDataInRealTime = false
        let ad = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input, sourcePixelBufferAttributes: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32ARGB, kCVPixelBufferWidthKey as String: width, kCVPixelBufferHeightKey as String: height])
        guard w.canAdd(input) else { return nil }
        w.add(input)
        guard w.startWriting() else { return nil }
        w.startSession(atSourceTime: .zero)
        // a short loop is held long enough to see: at least 2 seconds
        let reps = max(1, Int(ceil(2.0 * Double(fps) / Double(max(1, frames.count)))))
        var t: Int64 = 0
        for _ in 0..<reps {
            for f in frames {
                while !input.isReadyForMoreMediaData { Thread.sleep(forTimeInterval: 0.005) }
                guard let pool = ad.pixelBufferPool, let cg = f.cgImage else { continue }
                var pb: CVPixelBuffer?
                CVPixelBufferPoolCreatePixelBuffer(nil, pool, &pb)
                guard let buf = pb else { continue }
                CVPixelBufferLockBaseAddress(buf, [])
                if let ctx = CGContext(data: CVPixelBufferGetBaseAddress(buf), width: width, height: height, bitsPerComponent: 8,
                                       bytesPerRow: CVPixelBufferGetBytesPerRow(buf), space: CGColorSpaceCreateDeviceRGB(),
                                       bitmapInfo: CGImageAlphaInfo.noneSkipFirst.rawValue) {
                    ctx.draw(cg, in: CGRect(x: 0, y: 0, width: width, height: height))
                }
                CVPixelBufferUnlockBaseAddress(buf, [])
                ad.append(buf, withPresentationTime: CMTime(value: t, timescale: CMTimeScale(fps)))
                t += 1
            }
        }
        input.markAsFinished()
        let sem = DispatchSemaphore(value: 0)
        w.finishWriting { sem.signal() }
        sem.wait()
        return w.status == .completed ? url : nil
    }
}
