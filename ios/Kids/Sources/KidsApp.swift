import SwiftUI
import UIKit
import Shared

/// Little Eye Yeti: a first synth, drum machine and sampler for 5 to 10 year olds, with the same
/// sounds as on Android (the shared Kotlin instruments).
@main
struct LittleEyeYetiApp: App {
    init() {
        KidsAudio.shared.start()
        // `-page N` opens on a given page (the automated screenshot check)
        let args = ProcessInfo.processInfo.arguments
        if let i = args.firstIndex(of: "-page"), i + 1 < args.count, let p = Int32(args[i + 1]), (0...2).contains(p) { IosKids.shared.page = p }
        UIApplication.shared.isIdleTimerDisabled = true
    }
    var body: some Scene {
        WindowGroup {
            KidsScreenView()
                .ignoresSafeArea()
                .statusBarHidden(true)
                .persistentSystemOverlays(.hidden)
        }
    }
}

/// The UIKit screen (several fingers at once) inside SwiftUI.
struct KidsScreenView: UIViewRepresentable {
    func makeUIView(context: Context) -> KidsScreen { KidsScreen(frame: .zero) }
    func updateUIView(_ view: KidsScreen, context: Context) {}
}
