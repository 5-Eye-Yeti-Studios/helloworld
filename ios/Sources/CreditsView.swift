import SwiftUI

/// Credits & licences, as on Android: the notices (libraries, fonts, sound algorithms, amp, radio), then
/// the full licence texts that have to travel with the app (the fonts' OFL and Apache 2.0).
struct CreditsView: View {
    let close: () -> Void

    private static func text(_ name: String, _ ext: String, _ dir: String?) -> String {
        Bundle.main.url(forResource: name, withExtension: ext, subdirectory: dir).flatMap { try? String(contentsOf: $0) } ?? ""
    }
    private var parts: [(String, String)] {
        [("5 Eye Yeti", "Made by its author. Every instrument, effect, picture and sound in the app is original; "
            + "the notices below credit the open-source software, fonts and published methods it builds on."),
         ("Notices", Self.text("NOTICES", "txt", "licenses")),
         ("Press Start 2P: SIL Open Font License", Self.text("OFL-PressStart2P", "txt", nil)),
         ("Pixelify Sans: SIL Open Font License", Self.text("OFL-PixelifySans", "txt", nil)),
         ("Covered By Your Grace: SIL Open Font License", Self.text("OFL-CoveredByYourGrace", "txt", nil)),
         ("Apache License 2.0", Self.text("APACHE-2.0", "txt", "licenses"))]
            .filter { !$0.1.isEmpty }
    }

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Text("Credits & licences").font(Look.head(13)).foregroundColor(Pal.cream)
                Spacer()
                Key(title: "Done", color: Pal.aqua, minWidth: 70) { close() }
            }
            .padding(8)
            ScrollView {
                VStack(alignment: .leading, spacing: 10) {
                    ForEach(parts, id: \.0) { p in
                        VStack(alignment: .leading, spacing: 6) {
                            Text(p.0).font(Look.body(15)).foregroundColor(Pal.brownD)
                            Text(p.1).font(.system(size: 11, design: .monospaced)).foregroundColor(.black).textSelection(.enabled)
                        }
                        .padding(8).frame(maxWidth: .infinity, alignment: .leading).pixelBox(Pal.paper)
                    }
                }
                .padding(8)
            }
        }
        .background(Tv.wood.ignoresSafeArea())
    }
}
