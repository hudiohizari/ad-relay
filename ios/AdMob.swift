@preconcurrency import GoogleMobileAds
@preconcurrency import Shared // the name of your own Kotlin framework
@preconcurrency import UserMessagingPlatform

/// AdMob, with Google's consent form where the law asks for one. Its name in the rules is `admob`.
///
/// Your app id in AdMob goes into Info.plist, as `GADApplicationIdentifier`.
@MainActor
final class AdMob: @preconcurrency AdSource, @preconcurrency AdUnits, @preconcurrency AdConsentForm {
    let name = "admob"
    let forChildren = true

    /// Whether ads play without sound. Google has fewer ads for a muted app, so do not tie it to the game's own sound switch.
    var muted = false {
        didSet { if started { MobileAds.shared.isApplicationMuted = muted } }
    }

    private enum Asked { case no, asking, yes }

    private let interstitial: String
    private let rewarded: String
    private let places: [String: String]
    private let testDevices: [String]
    private let consent = ConsentInformation.shared
    private var asked = Asked.no
    private var askedForChild = false
    private var started = false
    private var audience: Audience?
    private weak var front: UIViewController?
    private var changed: () -> Void = {}

    /// - Parameters:
    ///   - interstitial: the ad unit for shows between two moments of the game.
    ///   - rewarded: the ad unit for rewards.
    ///   - places: ad units of their own for some places, by the name of the place.
    ///   - testDevices: phones that always get test ads. Their ids are in the log of the first ad request.
    init(interstitial: String, rewarded: String, places: [String: String] = [:], testDevices: [String] = []) {
        self.interstitial = interstitial
        self.rewarded = rewarded
        self.places = places
        self.testDevices = testDevices
    }

    var allowed: Bool { started && consent.canRequestAds }

    /// Until Google has answered for the first time, consent counts as needed.
    var needed: Bool {
        switch consent.consentStatus {
        case .required, .obtained: true
        case .unknown: asked == .asking
        default: false
        }
    }

    var privacyOptions: Bool { consent.privacyOptionsRequirementStatus == .required }

    private var forChild: Bool { audience?.age == .child }

    func unit(type: AdType, place: String) -> String { places[place] ?? (type == .interstitial ? interstitial : rewarded) }

    func onAnswer(changed: @escaping () -> Void) { self.changed = changed }

    func start(screen: UIViewController, audience: Audience) {
        self.audience = audience
        front = screen
        if started { configure() }
        if asked == .no || asked == .yes && askedForChild != forChild { ask() }
        // The answer of an earlier start counts at once.
        begin()
    }

    private func ask() {
        asked = .asking
        Task {
            var complete: Bool
            // The age may change on the way.
            repeat {
                askedForChild = forChild
                complete = await askOnce()
            } while askedForChild != forChild
            asked = complete ? .yes : .no
            begin()
            changed()
        }
    }

    /// False when the next start has to ask again. An earlier answer may still allow ads then.
    private func askOnce() async -> Bool {
        let parameters = RequestParameters()
        parameters.isTaggedForUnderAgeOfConsent = askedForChild
        do {
            // It also fails for an app without a consent message in AdMob.
            try await consent.requestConsentInfoUpdate(with: parameters)
            guard consent.consentStatus == .required, askedForChild == forChild else { return true }
            let form = try await UserMessagingPlatform.ConsentForm.load()
            guard askedForChild == forChild else { return true }
            guard let front else { return false }
            try await form.present(from: front)
            return true
        } catch {
            return false
        }
    }

    private func begin() {
        if started || !consent.canRequestAds { return }
        started = true
        configure()
        MobileAds.shared.isApplicationMuted = muted
        MobileAds.shared.start()
    }

    private func configure() {
        let setup = MobileAds.shared.requestConfiguration
        setup.testDeviceIdentifiers = testDevices
        setup.ageRestrictedTreatment = switch audience?.age {
        case .some(.child): .child
        case .some(.teen): .teen
        default: .unspecified
        }
        setup.maxAdContentRating = switch audience?.maxRating {
        case .some(.g): .general
        case .some(.pg): .parentalGuidance
        case .some(.t): .teen
        case .some(.ma): .matureAudience
        default: nil
        }
        setup.publisherPrivacyPersonalizationState = audience?.personalised == false ? .disabled : .default
    }

    func showPrivacyOptions(screen: UIViewController, closed: @escaping () -> Void) {
        Task {
            try? await UserMessagingPlatform.ConsentForm.presentPrivacyOptionsForm(from: screen)
            closed()
        }
    }

    func load(type: AdType, place: String, loaded: @escaping (LoadedAd) -> Void, failed: @escaping (String) -> Void) {
        let id = unit(type: type, place: place)
        Task {
            do {
                if type == .interstitial {
                    let ad = try await InterstitialAd.load(with: id, request: Request())
                    loaded(GoogleAd(ad) { screen, _ in ad.present(from: screen) })
                } else {
                    let ad = try await RewardedAd.load(with: id, request: Request())
                    // The reward comes from Google's own answer, never from the ad closing.
                    loaded(GoogleAd(ad) { screen, events in ad.present(from: screen) { events.rewarded() } })
                }
            } catch {
                failed(reason(error))
            }
        }
    }

    /// Google's own test ads, for a debug build: tapping one's own real ads can end an AdMob account.
    static let testAppId = "ca-app-pub-3940256099942544~1458002511"
    static let testInterstitial = "ca-app-pub-3940256099942544/4411468910"
    static let testRewarded = "ca-app-pub-3940256099942544/1712485313"
}

private func reason(_ error: Error) -> String {
    switch (error as NSError).code {
    case 1: "NO_FILL"
    case 2: "NETWORK_ERROR"
    case 5: "TIMEOUT"
    default: error.localizedDescription
    }
}

/// One ad and what it reports. Google holds on to its delegate only weakly, so it keeps itself while it is up.
@MainActor
private final class GoogleAd: NSObject, @preconcurrency LoadedAd, FullScreenContentDelegate {
    private let ad: FullScreenPresentingAd
    private let present: (UIViewController, AdEvents) -> Void
    private var events: AdEvents?
    private var whileUp: GoogleAd?

    init(_ ad: FullScreenPresentingAd, present: @escaping (UIViewController, AdEvents) -> Void) {
        self.ad = ad
        self.present = present
    }

    func show(screen: UIViewController, events: AdEvents) {
        self.events = events
        whileUp = self
        ad.fullScreenContentDelegate = self
        present(screen, events)
    }

    func adWillPresentFullScreenContent(_ ad: FullScreenPresentingAd) { events?.showed() }

    func adDidRecordImpression(_ ad: FullScreenPresentingAd) { events?.impression() }

    func adDidRecordClick(_ ad: FullScreenPresentingAd) { events?.clicked() }

    func ad(_ ad: FullScreenPresentingAd, didRecordPaidEventWith value: AdValue) {
        events?.paid(amount: value.value.doubleValue, currency: value.currencyCode)
    }

    func adDidDismissFullScreenContent(_ ad: FullScreenPresentingAd) {
        events?.dismissed()
        whileUp = nil
    }

    func ad(_ ad: FullScreenPresentingAd, didFailToPresentFullScreenContentWithError error: Error) {
        events?.failed(reason: error.localizedDescription)
        whileUp = nil
    }
}
