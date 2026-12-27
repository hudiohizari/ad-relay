@preconcurrency import Shared // the name of your own Kotlin framework
import UIKit
// One by one, because Yandex has an `AdType` too.
import class YandexMobileAds.AdRequest
import enum YandexMobileAds.AdErrorCode
import protocol YandexMobileAds.ImpressionData
import class YandexMobileAds.InterstitialAd
import protocol YandexMobileAds.InterstitialAdDelegate
import class YandexMobileAds.InterstitialAdLoader
import protocol YandexMobileAds.Reward
import class YandexMobileAds.RewardedAd
import protocol YandexMobileAds.RewardedAdDelegate
import class YandexMobileAds.RewardedAdLoader
import class YandexMobileAds.YandexAds

/// Yandex Ads. Its name in the rules is `yandex`. It starts only where the rules name it, and not where a consent form of another
/// source says that consent is needed. Without such a source in the rules nobody asks, so leave Yandex out of the order for those
/// countries.
@MainActor
final class Yandex: @preconcurrency AdSource, @preconcurrency AdUnits {
    let name = "yandex"
    private(set) var allowed = false

    /// Yandex does not offer its ads for apps made for children.
    let forChildren = false

    private let interstitial: String
    private let rewarded: String
    private let places: [String: String]
    private var limited = false

    /// - Parameters:
    ///   - interstitial: the ad unit for shows between two moments of the game, `R-M-...`.
    ///   - rewarded: the ad unit for rewards.
    ///   - places: ad units of their own for some places, by the name of the place.
    init(interstitial: String, rewarded: String, places: [String: String] = [:]) {
        self.interstitial = interstitial
        self.rewarded = rewarded
        self.places = places
    }

    func unit(type: AdType, place: String) -> String { places[place] ?? (type == .interstitial ? interstitial : rewarded) }

    func start(screen: UIViewController, audience: Audience) {
        if let age = audience.age { YandexAds.setAgeRestricted(age == .child) }
        // Said only when it is a no: nobody was asked, so a yes would not be true.
        if !audience.personalised || limited {
            limited = true
            YandexAds.setUserConsent(audience.personalised)
        }
        if !allowed { YandexAds.initializeSDK(completionHandler: nil) }
        allowed = true
    }

    func load(type: AdType, place: String, loaded: @escaping (LoadedAd) -> Void, failed: @escaping (String) -> Void) {
        let request = AdRequest(adUnitID: unit(type: type, place: place))
        // One for each load: two places may ask at the same time. It has to live until it answers.
        if type == .interstitial {
            let loader = InterstitialAdLoader()
            loader.loadAd(with: request) { answer in
                withExtendedLifetime(loader) {}
                switch answer {
                case .success(let ad): loaded(YandexInterstitial(ad))
                case .failure(let error): failed(reason(error))
                }
            }
        } else {
            let loader = RewardedAdLoader()
            loader.loadAd(with: request) { answer in
                withExtendedLifetime(loader) {}
                switch answer {
                case .success(let ad): loaded(YandexReward(ad))
                case .failure(let error): failed(reason(error))
                }
            }
        }
    }

    /// Yandex's own test ads.
    static let testInterstitial = "demo-interstitial-yandex"
    static let testRewarded = "demo-rewarded-yandex"
}

private func reason(_ error: Error) -> String {
    (error as NSError).code == AdErrorCode.noFill.rawValue ? "NO_FILL" : error.localizedDescription
}

/// What both kinds of ad report. Yandex holds on to its delegate only weakly, so it keeps itself while it is up.
@MainActor
private class YandexShow: NSObject {
    private var events: AdEvents?
    private var whileUp: YandexShow?

    func begin(_ events: AdEvents) {
        self.events = events
        whileUp = self
    }

    func showed() { events?.showed() }

    func clicked() { events?.clicked() }

    func rewarded() { events?.rewarded() }

    func impression(_ data: ImpressionData?) {
        events?.impression()
        // {"currency":"RUB","revenue":"0.0013", ...}
        guard let raw = data?.rawData.data(using: .utf8), let json = try? JSONSerialization.jsonObject(with: raw) as? [String: Any],
              let amount = (json["revenue"] as? String).flatMap(Double.init), let currency = json["currency"] as? String else { return }
        events?.paid(amount: amount, currency: currency)
    }

    func dismissed() {
        events?.dismissed()
        whileUp = nil
    }

    func failed(_ error: Error) {
        events?.failed(reason: reason(error))
        whileUp = nil
    }
}

private final class YandexInterstitial: YandexShow, @preconcurrency LoadedAd, InterstitialAdDelegate {
    private let ad: InterstitialAd

    init(_ ad: InterstitialAd) { self.ad = ad }

    func show(screen: UIViewController, events: AdEvents) {
        begin(events)
        ad.delegate = self
        ad.show(from: screen)
    }

    func interstitialAdDidShow(_ interstitialAd: InterstitialAd) { showed() }
    func interstitialAdDidClick(_ interstitialAd: InterstitialAd) { clicked() }
    func interstitialAdDidDismiss(_ interstitialAd: InterstitialAd) { dismissed() }
    func interstitialAd(_ interstitialAd: InterstitialAd, didTrackImpression impressionData: ImpressionData?) { impression(impressionData) }
    func interstitialAd(_ interstitialAd: InterstitialAd, didFailToShow error: Error) { failed(error) }
}

private final class YandexReward: YandexShow, @preconcurrency LoadedAd, RewardedAdDelegate {
    private let ad: RewardedAd

    init(_ ad: RewardedAd) { self.ad = ad }

    func show(screen: UIViewController, events: AdEvents) {
        begin(events)
        ad.delegate = self
        ad.show(from: screen)
    }

    func rewardedAdDidShow(_ rewardedAd: RewardedAd) { showed() }
    func rewardedAdDidClick(_ rewardedAd: RewardedAd) { clicked() }
    func rewardedAdDidDismiss(_ rewardedAd: RewardedAd) { dismissed() }
    func rewardedAd(_ rewardedAd: RewardedAd, didReward reward: Reward) { rewarded() }
    func rewardedAd(_ rewardedAd: RewardedAd, didTrackImpression impressionData: ImpressionData?) { impression(impressionData) }
    func rewardedAd(_ rewardedAd: RewardedAd, didFailToShow error: Error) { failed(error) }
}
