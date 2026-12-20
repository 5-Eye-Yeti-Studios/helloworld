import SwiftUI
import Shared

/// The arranger (the Arrangement view): the song laid out in time, on the shared arranger (the same rules as
/// Android). A lane per block and per added audio track. Tap the ruler or an empty spot to put the
/// playhead there; tap a clip to select it, drag it to move it (to another of its lanes too), drag its
/// right edge to stretch it or its left edge to trim it; hold it for duplicate, split, copy and delete.
/// Drag empty space to scroll, pinch to zoom. The crate along the bottom lays the selected lane's clips
/// and takes at the playhead.
struct ArrangerView: View {
    let close: () -> Void
    @ObservedObject private var m = StudioModel.shared
    private var a: Arranger { m.s.arranger }
    @State private var scroll: CGFloat = 0          // ticks at the left edge
    @State private var zoom: CGFloat = 0.06         // points per tick
    @State private var pinchFrom: CGFloat = 0
    @State private var drag: Drag?
    @State private var menuItem: String?

    private let laneH: CGFloat = 54, head: CGFloat = 118, ruler: CGFloat = 22
    enum What { case pan, move, stretch, trim, playhead }
    struct Drag { var what: What; var item: String?; var startTick: Int; var startLen: Int; var startScroll: CGFloat; var lane: String }

    var body: some View {
        let _ = m.tick
        ZStack(alignment: .bottom) {
            Look.night.ignoresSafeArea()
            VStack(spacing: 6) {
                bar
                GeometryReader { geo in
                    HStack(spacing: 0) {
                        lanesColumn
                        timeline(width: geo.size.width - head)
                    }
                }
                crate
            }
            .padding(8)
            Toast()
        }
        .onAppear { a.enter() }
        .onDisappear { a.leave() }
        .confirmationDialog(menuItem.map { a.itemName(id: $0) } ?? "", isPresented: Binding(get: { menuItem != nil }, set: { if !$0 { menuItem = nil } }), titleVisibility: .visible) {
            if let id = menuItem {
                Button("Duplicate (after it)") { a.duplicate(id: id) }
                Button("Split at the playhead") { a.split(id: id, tick: Int32(a.playhead)) }
                Button("Copy") { a.takeCopy(id: id) }
                Button("Loop it") { a.select(id: id); if a.loopOn { a.toggleLoop() }; a.toggleLoop() }
                Button("Delete", role: .destructive) { a.delete(id: id) }
            }
        }
    }

    // ------------------------------------------------------------------ the top bar
    private var bar: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 5) {
                Key(title: "◀\u{FE0E}", color: Look.purple) { a.leave(); m.s.save(); close() }
                Key(title: a.playing ? "■\u{FE0E}" : "▶\u{FE0E}", color: Look.green, on: a.playing) { a.play() }
                Key(title: "⏮\u{FE0E}", color: Look.purple) { a.rewind(); scroll = 0 }
                Key(title: a.recording ? "■ REC" : "● REC", color: Look.red, on: a.recording) { a.record() }
                Key(title: "LOOP", color: Look.yellow, on: a.loopOn) { a.toggleLoop() }
                Menu {
                    ForEach(Array(a.snapNames().enumerated()), id: \.offset) { i, n in Button(n) { a.setSnap(v: Int32(i)) } }
                } label: { Text("SNAP " + a.snapNames()[Int(a.snap)]).font(Look.body(15)).foregroundColor(Look.ink).padding(.horizontal, 10).frame(minHeight: 38).plate() }
                if a.canAddTrack() { Key(title: "+ TRACK", color: Look.accent(1)) { a.addTrack() } }
                if a.canPaste { Key(title: "PASTE", color: Look.accent(3)) { a.paste(laneId: a.selectedLane, tick: Int32(a.playhead)) } }
                Key(title: "−", color: Look.purple) { zoom = max(0.008, zoom / 1.5) }
                Key(title: "+", color: Look.purple) { zoom = min(0.6, zoom * 1.5) }
                TimelineView(.periodic(from: .now, by: 0.1)) { _ in
                    let p = a.position, b = Double(a.barTicks), q = Double(a.beatTicks)
                    Text("\(Int(p / b) + 1).\(Int(p.truncatingRemainder(dividingBy: b) / q) + 1)").font(Look.body(14)).foregroundColor(Look.ink).frame(width: 60, height: 38).plate(Look.faceD)
                }
                Text("ARRANGER").font(Look.head(11)).foregroundColor(Look.hi)
            }
        }
    }

    // ------------------------------------------------------------------ lane headers
    private var lanesColumn: some View {
        VStack(spacing: 0) {
            Color.clear.frame(height: ruler)
            ForEach(a.laneIds(), id: \.self) { id in
                let sel = a.selectedLane == id
                VStack(alignment: .leading, spacing: 3) {
                    HStack(spacing: 4) {
                        BlockIcon(id: a.laneIsTrack(id: id) ? "" : id).frame(width: 16, height: 16).opacity(a.laneIsTrack(id: id) ? 0 : 1)
                        Text(a.laneTitle(id: id)).font(Look.body(12)).foregroundColor(sel ? .white : Look.ink).lineLimit(1)
                    }
                    HStack(spacing: 3) {
                        small("M", on: a.isMuted(id: id), color: Look.yellow) { a.toggleMute(laneId: id) }
                        small("ARM", on: a.isArmed(id: id), color: Look.red) { a.toggleArm(id: id) }
                    }
                }
                .padding(4).frame(width: head - 6, height: laneH - 4, alignment: .leading)
                .plate(sel ? Look.accent(2) : Look.face)
                .frame(height: laneH)
                .onTapGesture { a.selectLane(id: id) }
                .contextMenu {
                    if a.laneIsTrack(id: id), let ch = Int(id.dropFirst(5)) { Button("Take the \(a.laneTitle(id: id)) track out", role: .destructive) { a.removeTrack(ch: Int32(ch)) } }
                }
            }
            Spacer()
        }
        .frame(width: head)
    }
    private func small(_ t: String, on: Bool, color: Color, _ act: @escaping () -> Void) -> some View {
        Text(t).font(Look.body(11)).foregroundColor(on ? .white : Look.ink).padding(.horizontal, 6).frame(height: 20)
            .background(on ? color : Look.faceD).overlay(Rectangle().stroke(Look.ink, lineWidth: 1)).onTapGesture(perform: act)
    }

    // ------------------------------------------------------------------ the timeline
    private func x(_ tick: Double) -> CGFloat { CGFloat(tick - Double(scroll)) * zoom }
    private func tick(_ x: CGFloat) -> Int { Int(Double(x / zoom) + Double(scroll)) }

    private func timeline(width: CGFloat) -> some View {
        let lanes = a.laneIds()
        return TimelineView(.animation(minimumInterval: 1.0 / 30, paused: !a.playing)) { _ in
            Canvas { ctx, size in
                ctx.fill(Path(CGRect(origin: .zero, size: size)), with: .color(Look.ink))
                let bar = Double(a.barTicks), beat = Double(a.beatTicks)
                // the ruler and the bar lines
                let firstBar = max(0, Int(Double(scroll) / bar))
                var b = firstBar
                while x(Double(b) * bar) < size.width {
                    let bx = x(Double(b) * bar)
                    ctx.fill(Path(CGRect(x: bx, y: 0, width: 1, height: size.height)), with: .color(Look.shade))
                    if zoom * CGFloat(bar) > 26 || b % 4 == 0 { ctx.draw(Text("\(b + 1)").font(Look.body(11)).foregroundColor(Look.hi), at: CGPoint(x: bx + 4, y: ruler / 2), anchor: .leading) }
                    if zoom * CGFloat(beat) > 14 { for q in 1..<4 { ctx.fill(Path(CGRect(x: x(Double(b) * bar + Double(q) * beat), y: ruler, width: 1, height: size.height)), with: .color(Look.deep)) } }
                    b += 1
                }
                // the loop region
                if a.loopOn { ctx.fill(Path(CGRect(x: x(Double(a.loopStart)), y: 0, width: CGFloat(a.loopEnd - a.loopStart) * zoom, height: ruler)), with: .color(Look.yellow.opacity(0.6))) }
                // lanes
                for (k, id) in lanes.enumerated() {
                    let y = ruler + CGFloat(k) * laneH
                    ctx.fill(Path(CGRect(x: 0, y: y + laneH - 1, width: size.width, height: 1)), with: .color(Look.deep))
                    if a.selectedLane == id { ctx.fill(Path(CGRect(x: 0, y: y, width: size.width, height: laneH)), with: .color(Look.accent(2).opacity(0.10))) }
                }
                // the items
                for id in a.itemIds() {
                    guard let k = lanes.firstIndex(of: a.itemLane(id: id)) else { continue }
                    let st = Double(a.itemStart(id: id)), len = Double(a.itemLength(id: id))
                    let r = CGRect(x: x(st), y: ruler + CGFloat(k) * laneH + 3, width: max(4, CGFloat(len) * zoom), height: laneH - 7)
                    if r.maxX < 0 || r.minX > size.width { continue }
                    let sel = a.selected == id
                    let col = Look.accent(k)
                    ctx.fill(Path(r), with: .color(col.opacity(sel ? 0.95 : 0.7)))
                    ctx.stroke(Path(r), with: .color(sel ? .white : Look.ink), lineWidth: sel ? 2 : 1)
                    if a.itemIsAudio(id: id) {
                        let n = max(4, min(200, Int(r.width / 3)))
                        let w = a.itemWave(id: id, n: Int32(n))
                        for (i, v) in w.enumerated() {
                            let h = CGFloat(truncating: v) * (r.height - 14)
                            ctx.fill(Path(CGRect(x: r.minX + CGFloat(i) * r.width / CGFloat(n), y: r.midY + 6 - h / 2, width: max(1, r.width / CGFloat(n) - 1), height: max(1, h))), with: .color(Look.ink.opacity(0.6)))
                        }
                    } else {
                        let notes = a.itemNotes(id: id).map { Int(truncating: $0) }
                        var i = 0
                        while i + 1 < notes.count {
                            let nx = r.minX + CGFloat(notes[i]) * zoom, ny = r.maxY - 3 - CGFloat((notes[i + 1] - 24) % 48) / 48 * (r.height - 16)
                            ctx.fill(Path(CGRect(x: nx, y: ny, width: max(2, zoom * CGFloat(a.beatTicks) / 4), height: 2)), with: .color(Look.ink.opacity(0.7)))
                            i += 2
                        }
                    }
                    ctx.draw(Text(a.itemName(id: id)).font(Look.body(11)).foregroundColor(Look.ink), at: CGPoint(x: max(r.minX, 0) + 4, y: r.minY + 7), anchor: .leading)
                    if sel { // handles to stretch and trim
                        ctx.fill(Path(CGRect(x: r.maxX - 6, y: r.minY, width: 6, height: r.height)), with: .color(.white.opacity(0.8)))
                        ctx.fill(Path(CGRect(x: r.minX, y: r.minY, width: 6, height: r.height)), with: .color(.white.opacity(0.5)))
                    }
                }
                // the playhead
                let px = x(a.position)
                ctx.fill(Path(CGRect(x: px - 1, y: 0, width: 2, height: size.height)), with: .color(Look.red))
                _ = m.tick
            }
        }
        .frame(width: width)
        .contentShape(Rectangle())
        .gesture(DragGesture(minimumDistance: 0).onChanged { v in dragged(v, lanes: lanes) }.onEnded { v in ended(v, lanes: lanes) })
        .simultaneousGesture(MagnificationGesture().onChanged { s in
            if pinchFrom == 0 { pinchFrom = zoom }
            zoom = max(0.008, min(0.6, pinchFrom * s))
        }.onEnded { _ in pinchFrom = 0 })
    }

    private func hitItem(_ p: CGPoint, lanes: [String]) -> (String, What)? {
        let k = Int((p.y - ruler) / laneH)
        guard p.y > ruler, k >= 0, k < lanes.count else { return nil }
        for id in a.itemIds().reversed() where a.itemLane(id: id) == lanes[k] {
            let x0 = x(Double(a.itemStart(id: id))), x1 = x0 + CGFloat(a.itemLength(id: id)) * zoom
            if p.x >= x0 - 4 && p.x <= x1 + 4 {
                let sel = a.selected == id
                if sel && p.x > x1 - 14 { return (id, .stretch) }
                if sel && p.x < x0 + 12 && x1 - x0 > 40 { return (id, .trim) }
                return (id, .move)
            }
        }
        return nil
    }

    private func dragged(_ v: DragGesture.Value, lanes: [String]) {
        if drag == nil {
            let p = v.startLocation
            if p.y < ruler { drag = Drag(what: .playhead, item: nil, startTick: 0, startLen: 0, startScroll: scroll, lane: "") }
            else if let (id, what) = hitItem(p, lanes: lanes) {
                drag = Drag(what: what, item: id, startTick: Int(a.itemStart(id: id)), startLen: Int(a.itemLength(id: id)), startScroll: scroll, lane: a.itemLane(id: id))
            } else { drag = Drag(what: .pan, item: nil, startTick: 0, startLen: 0, startScroll: scroll, lane: "") }
        }
        guard let d = drag else { return }
        let dt = Int(v.translation.width / zoom)
        let moved = abs(v.translation.width) > 6 || abs(v.translation.height) > 6
        switch d.what {
        case .pan: if moved { scroll = max(0, d.startScroll - v.translation.width / zoom) }
        case .playhead: a.setPlayhead(tick: Int32(max(0, tick(v.location.x))))
        case .move:
            guard moved, let id = d.item else { return }
            if a.selected != id { a.select(id: id) }
            let k = Int((v.location.y - ruler) / laneH)
            let lane = (k >= 0 && k < lanes.count) ? lanes[k] : d.lane
            a.move(id: id, tick: Int32(max(0, d.startTick + dt)), laneId: lane)
        case .stretch: if let id = d.item { a.resize(id: id, length: Int32(max(1, d.startLen + dt))) }
        case .trim: if let id = d.item { a.trimStart(id: id, tick: Int32(max(0, d.startTick + dt))) }
        }
    }

    private func ended(_ v: DragGesture.Value, lanes: [String]) {
        defer { drag = nil }
        guard let d = drag else { return }
        let tap = abs(v.translation.width) < 6 && abs(v.translation.height) < 6
        switch d.what {
        case .pan:
            if tap {
                // an empty spot: the playhead goes there, and that lane is selected
                a.select(id: nil)
                let k = Int((v.location.y - ruler) / laneH)
                if k >= 0 && k < lanes.count { a.selectLane(id: lanes[k]) }
                a.setPlayhead(tick: Int32(max(0, tick(v.location.x))))
            }
        case .move:
            if tap, let id = d.item { if a.selected == id { menuItem = id } else { a.select(id: id) } }
            else { a.committed() }
        case .stretch, .trim: a.committed()
        case .playhead: break
        }
    }

    // ------------------------------------------------------------------ the crate
    private var crate: some View {
        HStack(spacing: 5) {
            Text(a.selectedLane.map { "CRATE · " + a.laneTitle(id: $0) } ?? "CRATE").font(Look.head(10)).foregroundColor(Look.hi).frame(width: 150, alignment: .leading)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 5) {
                    let lane = a.selectedLane ?? ""
                    let ids = a.crate(laneId: lane)
                    if ids.isEmpty { Text(lane.isEmpty ? "Select a lane" : "Nothing recorded on this lane yet: record clips in the studio, or arm the lane and ● REC here").font(Look.body(12)).foregroundColor(Look.hi) }
                    ForEach(ids, id: \.self) { ref in
                        Key(title: m.s.nameOf(id: ref), color: Look.accent(3)) { _ = a.place(ref: ref, laneId: lane, tick: Int32(a.playhead)) }
                    }
                }
            }
            Text("Tap a clip to lay it at the playhead · tap a selected clip for more").font(Look.body(11)).foregroundColor(Look.hi).lineLimit(2).frame(width: 190)
        }
        .frame(height: 44)
    }
}
