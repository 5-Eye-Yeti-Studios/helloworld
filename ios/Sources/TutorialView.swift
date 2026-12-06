import SwiftUI
import Shared

/// The tour of the studio (the same pages as on Android, from the shared Tutorial): a cream card over
/// the dimmed studio, a page at a time, with Back, Next and Skip. It opens by itself the first time the
/// studio opens, and from ☰ › Tutorial.
struct TutorialView: View {
    @State var page: Int
    let close: () -> Void
    private let t = Tutorial.shared

    var body: some View {
        let n = Int(t.count()), i = min(max(page, 0), n - 1)
        ZStack {
            Color.black.opacity(0.55).ignoresSafeArea().onTapGesture {}
            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    Text(t.title(i: Int32(i))).font(Look.head(12)).foregroundColor(Pal.cream).lineLimit(2).minimumScaleFactor(0.6)
                    Spacer()
                    Text("\(i + 1)/\(n)").font(Look.body(13)).foregroundColor(Pal.cream)
                }
                .padding(8).background(Pal.brownD)
                ScrollView {
                    Text(t.body(i: Int32(i), ios: true)).font(Look.body(16)).foregroundColor(.black)
                        .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 10)
                }
                HStack(spacing: 6) {
                    ForEach(0..<n, id: \.self) { k in Rectangle().fill(k == i ? Pal.orange : Pal.brownL.opacity(0.5)).frame(width: 7, height: 7) }
                    Spacer()
                    if i < n - 1 { Key(title: "Skip", color: Pal.brownL, minWidth: 60) { close() } }
                    if i > 0 { Key(title: "◀ Back", color: Pal.paper, minWidth: 70) { page = i - 1 } }
                    if i < n - 1 { Key(title: "Next ▶", color: Pal.aqua, minWidth: 80) { page = i + 1 } }
                    else { Key(title: "Let's play", color: Pal.green, minWidth: 100) { close() } }
                }
                .padding([.horizontal, .bottom], 8)
            }
            .frame(maxWidth: 560, maxHeight: 320)
            .pixelBox(Pal.cream)
            .padding(16)
        }
    }
}
