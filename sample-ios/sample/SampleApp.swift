import Shared
import SwiftUI

@main
struct SampleApp: App {
    var body: some Scene {
        WindowGroup { Game().ignoresSafeArea() }
    }
}

private struct Game: UIViewControllerRepresentable {
    /// One for the app: the library is made once.
    private static let screen = MainViewControllerKt.MainViewController(sources: [
        AdMob(interstitial: AdMob.testInterstitial, rewarded: AdMob.testRewarded),
        Yandex(interstitial: Yandex.testInterstitial, rewarded: Yandex.testRewarded),
    ])

    func makeUIViewController(context: Context) -> UIViewController { Self.screen }

    func updateUIViewController(_ screen: UIViewController, context: Context) {}
}
