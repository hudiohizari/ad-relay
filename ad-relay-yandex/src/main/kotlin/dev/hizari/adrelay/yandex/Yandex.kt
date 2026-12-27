package dev.hizari.adrelay.yandex

import android.content.Context
import com.yandex.mobile.ads.common.AdError
import com.yandex.mobile.ads.common.AdRequest
import com.yandex.mobile.ads.common.AdRequestError
import com.yandex.mobile.ads.common.ImpressionData
import com.yandex.mobile.ads.common.YandexAds
import com.yandex.mobile.ads.interstitial.InterstitialAd
import com.yandex.mobile.ads.interstitial.InterstitialAdEventListener
import com.yandex.mobile.ads.interstitial.InterstitialAdLoadListener
import com.yandex.mobile.ads.interstitial.InterstitialAdLoader
import com.yandex.mobile.ads.rewarded.Reward
import com.yandex.mobile.ads.rewarded.RewardedAd
import com.yandex.mobile.ads.rewarded.RewardedAdEventListener
import com.yandex.mobile.ads.rewarded.RewardedAdLoadListener
import com.yandex.mobile.ads.rewarded.RewardedAdLoader
import dev.hizari.adrelay.AdEvents
import dev.hizari.adrelay.AdSource
import dev.hizari.adrelay.AdType
import dev.hizari.adrelay.AdUnits
import dev.hizari.adrelay.Age
import dev.hizari.adrelay.Audience
import dev.hizari.adrelay.LoadedAd
import dev.hizari.adrelay.Screen
import org.json.JSONException
import org.json.JSONObject

/**
 * Yandex Ads. Its name in the rules is `yandex`. It starts only where the rules name it, and not where a consent form of another source
 * says that consent is needed. Without such a source in the rules nobody asks, so leave Yandex out of the order for those countries.
 *
 * @param interstitial the ad unit for shows between two moments of the game, `R-M-...`.
 * @param rewarded the ad unit for rewards.
 * @param places ad units of their own for some places, by the name of the place.
 */
public class Yandex(
    private val interstitial: String,
    private val rewarded: String,
    private val places: Map<String, String> = emptyMap(),
) : AdSource, AdUnits {
    override val name: String = "yandex"
    override val allowed: Boolean get() = context != null

    /** Yandex is not on Google Play's list of ad SDKs for children. */
    override val forChildren: Boolean = false

    private var context: Context? = null
    private var limited = false

    override fun unit(type: AdType, place: String): String = places[place] ?: if (type == AdType.Interstitial) interstitial else rewarded

    override fun start(screen: Screen, audience: Audience) {
        val first = context == null
        context = screen.applicationContext
        audience.age?.let { YandexAds.setAgeRestricted(it == Age.Child) }
        // Said only when it is a no: nobody was asked, so a yes would not be true.
        if (!audience.personalised || limited) {
            limited = true
            YandexAds.setUserConsent(audience.personalised)
        }
        if (first) YandexAds.initialize(screen.applicationContext) {}
    }

    override fun load(type: AdType, place: String, loaded: (LoadedAd) -> Unit, failed: (reason: String) -> Unit) {
        val context = context ?: return failed("not started")
        val request = AdRequest.Builder(unit(type, place)).build()
        when (type) {
            AdType.Interstitial -> InterstitialAdLoader(context).loadAd(request, object : InterstitialAdLoadListener {
                override fun onAdLoaded(interstitialAd: InterstitialAd) = loaded(object : LoadedAd {
                    override fun show(screen: Screen, events: AdEvents) {
                        interstitialAd.setAdEventListener(object : InterstitialAdEventListener {
                            override fun onAdShown() = events.showed()
                            override fun onAdImpression(impressionData: ImpressionData?) = events.impression(impressionData)
                            override fun onAdClicked() = events.clicked()
                            override fun onAdDismissed() {
                                interstitialAd.setAdEventListener(null)
                                events.dismissed()
                            }

                            override fun onAdFailedToShow(adError: AdError) {
                                interstitialAd.setAdEventListener(null)
                                events.failed(adError.description)
                            }
                        })
                        interstitialAd.show(screen)
                    }
                })

                override fun onAdFailedToLoad(error: AdRequestError) = failed(reason(error))
            })
            AdType.Rewarded -> RewardedAdLoader(context).loadAd(request, object : RewardedAdLoadListener {
                override fun onAdLoaded(rewarded: RewardedAd) = loaded(object : LoadedAd {
                    override fun show(screen: Screen, events: AdEvents) {
                        rewarded.setAdEventListener(object : RewardedAdEventListener {
                            override fun onAdShown() = events.showed()
                            override fun onAdImpression(impressionData: ImpressionData?) = events.impression(impressionData)
                            override fun onAdClicked() = events.clicked()
                            override fun onRewarded(reward: Reward) = events.rewarded()
                            override fun onAdDismissed() {
                                rewarded.setAdEventListener(null)
                                events.dismissed()
                            }

                            override fun onAdFailedToShow(adError: AdError) {
                                rewarded.setAdEventListener(null)
                                events.failed(adError.description)
                            }
                        })
                        rewarded.show(screen)
                    }
                })

                override fun onAdFailedToLoad(error: AdRequestError) = failed(reason(error))
            })
        }
    }

    private fun reason(error: AdRequestError) = when (error.code) {
        AdRequestError.Code.NO_FILL -> "NO_FILL"
        AdRequestError.Code.NETWORK_ERROR -> "NETWORK_ERROR"
        else -> error.description
    }

    private fun AdEvents.impression(data: ImpressionData?) {
        impression()
        // {"currency":"RUB","revenue":"0.0013", ...}
        val json = try {
            JSONObject(data?.rawData ?: return)
        } catch (_: JSONException) {
            return
        }
        val amount = json.optString("revenue").toDoubleOrNull() ?: return
        val currency = json.optString("currency").ifEmpty { return }
        paid(amount, currency)
    }

    /** Yandex's own test ads. */
    public companion object {
        public const val TEST_INTERSTITIAL: String = "demo-interstitial-yandex"
        public const val TEST_REWARDED: String = "demo-rewarded-yandex"
    }
}
