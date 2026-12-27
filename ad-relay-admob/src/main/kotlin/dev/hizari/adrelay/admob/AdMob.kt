package dev.hizari.adrelay.admob

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import com.google.android.libraries.ads.mobile.sdk.MobileAds
import com.google.android.libraries.ads.mobile.sdk.common.AdEventCallback
import com.google.android.libraries.ads.mobile.sdk.common.AdLoadCallback
import com.google.android.libraries.ads.mobile.sdk.common.AdRequest
import com.google.android.libraries.ads.mobile.sdk.common.AdValue
import com.google.android.libraries.ads.mobile.sdk.common.AgeRestrictedTreatment
import com.google.android.libraries.ads.mobile.sdk.common.FullScreenContentError
import com.google.android.libraries.ads.mobile.sdk.common.LoadAdError
import com.google.android.libraries.ads.mobile.sdk.common.RequestConfiguration
import com.google.android.libraries.ads.mobile.sdk.initialization.InitializationConfig
import com.google.android.libraries.ads.mobile.sdk.interstitial.InterstitialAd
import com.google.android.libraries.ads.mobile.sdk.interstitial.InterstitialAdEventCallback
import com.google.android.libraries.ads.mobile.sdk.rewarded.RewardedAd
import com.google.android.libraries.ads.mobile.sdk.rewarded.RewardedAdEventCallback
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import dev.hizari.adrelay.AdEvents
import dev.hizari.adrelay.AdSource
import dev.hizari.adrelay.AdType
import dev.hizari.adrelay.AdUnits
import dev.hizari.adrelay.Age
import dev.hizari.adrelay.Audience
import dev.hizari.adrelay.ConsentForm
import dev.hizari.adrelay.LoadedAd
import dev.hizari.adrelay.Rating
import dev.hizari.adrelay.Screen
import java.lang.ref.WeakReference
import kotlin.concurrent.thread

/**
 * AdMob, through Google's Next-Gen SDK, with Google's consent form where the law asks for one. Its name in the rules is `admob`.
 *
 * Google's classic `play-services-ads` cannot be in the same app.
 *
 * @param appId the id of the app in AdMob, `ca-app-pub-...~...`.
 * @param interstitial the ad unit for shows between two moments of the game.
 * @param rewarded the ad unit for rewards.
 * @param places ad units of their own for some places, by the name of the place.
 * @param testDevices phones that always get test ads. Their ids are in the log of the first ad request.
 */
public class AdMob(
    private val appId: String,
    private val interstitial: String,
    private val rewarded: String,
    private val places: Map<String, String> = emptyMap(),
    private val testDevices: List<String> = emptyList(),
) : AdSource, AdUnits, ConsentForm {
    override val name: String = "admob"
    override val forChildren: Boolean = true

    /** Whether ads play without sound. Google has fewer ads for a muted app, so do not tie it to the game's own sound switch. */
    public var muted: Boolean = false
        set(value) {
            field = value
            if (started) MobileAds.setUserMutedApp(value)
        }

    private enum class Asked { No, Asking, Yes }

    private val main = Handler(Looper.getMainLooper())
    private var consent: ConsentInformation? = null
    private var asked = Asked.No
    private var askedForChild = false

    /** The newest screen of the game: the one that asked may be gone by the time the form is there. */
    private var front = WeakReference<Activity>(null)
    private var changed: () -> Unit = {}
    private var audience = Audience()

    /** The SDK takes its first settings with it as it starts, on another thread; until then no ad may be asked for. */
    private var starting = false

    @Volatile
    private var started = false

    override val allowed: Boolean get() = started && consent?.canRequestAds() == true

    /** Until Google has answered for the first time, consent counts as needed. */
    override val needed: Boolean
        get() = when (consent?.consentStatus) {
            ConsentInformation.ConsentStatus.REQUIRED, ConsentInformation.ConsentStatus.OBTAINED -> true
            ConsentInformation.ConsentStatus.UNKNOWN -> asked == Asked.Asking
            else -> false
        }

    override val privacyOptions: Boolean
        get() = consent?.privacyOptionsRequirementStatus == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED

    override fun unit(type: AdType, place: String): String = places[place] ?: if (type == AdType.Interstitial) interstitial else rewarded

    override fun onAnswer(changed: () -> Unit) {
        this.changed = changed
    }

    override fun start(screen: Screen, audience: Audience) {
        this.audience = audience
        front = WeakReference(screen)
        val context = screen.applicationContext
        if (started) MobileAds.setRequestConfiguration(configuration())
        val consent = consent ?: UserMessagingPlatform.getConsentInformation(context).also { consent = it }
        if (asked == Asked.No || asked == Asked.Yes && askedForChild != forChild) ask(screen, consent)
        // The answer of an earlier start counts at once, but Google tells it only after it was asked for a new one.
        begin(context)
    }

    private val forChild get() = audience.age == Age.Child

    private fun ask(screen: Activity, consent: ConsentInformation) {
        val context = screen.applicationContext
        asked = Asked.Asking
        askedForChild = forChild
        consent.requestConsentInfoUpdate(
            screen,
            ConsentRequestParameters.Builder().setAdMobAppId(appId).setTagForUnderAgeOfConsent(forChild).build(),
            {
                if (askedForChild != forChild || consent.consentStatus != ConsentInformation.ConsentStatus.REQUIRED) answered(context, true)
                else UserMessagingPlatform.loadConsentForm(context, { form ->
                    val now = front()
                    if (now == null || askedForChild != forChild) askAgain(consent) else form.show(now) { error -> answered(context, error == null) }
                }, { answered(context, false) })
            },
            // It also fails for an app without a consent message in AdMob; an earlier answer may still allow ads.
            { answered(context, false) },
        )
    }

    private fun front() = front.get()?.takeUnless { it.isFinishing || it.isDestroyed }

    /** The age changed on the way, or no screen was there for the form; without one the next start asks. */
    private fun askAgain(consent: ConsentInformation) {
        asked = Asked.No
        front()?.let { ask(it, consent) }
    }

    private fun answered(context: Context, complete: Boolean) {
        val consent = consent
        if (askedForChild != forChild && consent != null) return askAgain(consent)
        asked = if (complete) Asked.Yes else Asked.No
        begin(context)
        changed()
    }

    private fun begin(context: Context) {
        if (starting || consent?.canRequestAds() != true) return
        starting = true
        val config = InitializationConfig.Builder(appId).setRequestConfiguration(configuration()).build()
        thread(name = "ad-relay-admob") {
            MobileAds.initialize(context, config) {}
            main.post {
                started = true
                MobileAds.setRequestConfiguration(configuration())
                if (muted) MobileAds.setUserMutedApp(true)
                changed()
            }
        }
    }

    private fun configuration() = RequestConfiguration.Builder().apply {
        setTestDeviceIds(testDevices)
        when (audience.age) {
            Age.Child -> setAgeRestrictedTreatment(AgeRestrictedTreatment.CHILD)
            Age.Teen -> setAgeRestrictedTreatment(AgeRestrictedTreatment.TEEN)
            Age.Adult, null -> Unit
        }
        when (audience.maxRating) {
            Rating.G -> setMaxAdContentRating(RequestConfiguration.MaxAdContentRating.MAX_AD_CONTENT_RATING_G)
            Rating.PG -> setMaxAdContentRating(RequestConfiguration.MaxAdContentRating.MAX_AD_CONTENT_RATING_PG)
            Rating.T -> setMaxAdContentRating(RequestConfiguration.MaxAdContentRating.MAX_AD_CONTENT_RATING_T)
            Rating.MA -> setMaxAdContentRating(RequestConfiguration.MaxAdContentRating.MAX_AD_CONTENT_RATING_MA)
            null -> Unit
        }
        if (!audience.personalised) setPublisherPrivacyPersonalizationState(RequestConfiguration.PublisherPrivacyPersonalizationState.DISABLED)
    }.build()

    override fun showPrivacyOptions(screen: Screen, closed: () -> Unit) {
        UserMessagingPlatform.showPrivacyOptionsForm(screen) { closed() }
    }

    override fun load(type: AdType, place: String, loaded: (LoadedAd) -> Unit, failed: (reason: String) -> Unit) {
        val request = AdRequest.Builder(unit(type, place)).build()
        when (type) {
            AdType.Interstitial -> InterstitialAd.load(request, object : AdLoadCallback<InterstitialAd> {
                override fun onAdLoaded(ad: InterstitialAd) = loaded(object : LoadedAd {
                    override fun show(screen: Screen, events: AdEvents) {
                        ad.adEventCallback = object : InterstitialAdEventCallback, AdEventCallback by Report(events, { ad.adEventCallback = null }) {}
                        ad.show(screen)
                    }
                })

                override fun onAdFailedToLoad(adError: LoadAdError) = failed(adError.code.name)
            })
            AdType.Rewarded -> RewardedAd.load(request, object : AdLoadCallback<RewardedAd> {
                override fun onAdLoaded(ad: RewardedAd) = loaded(object : LoadedAd {
                    override fun show(screen: Screen, events: AdEvents) {
                        ad.adEventCallback = object : RewardedAdEventCallback, AdEventCallback by Report(events, { ad.adEventCallback = null }) {}
                        // The reward comes from Google's own answer, never from the ad closing.
                        ad.show(screen) { events.rewarded() }
                    }
                })

                override fun onAdFailedToLoad(adError: LoadAdError) = failed(adError.code.name)
            })
        }
    }

    /** [over] lets go of the game, which the ad would otherwise hold on to. */
    private class Report(private val events: AdEvents, private val over: () -> Unit) : AdEventCallback {
        override fun onAdShowedFullScreenContent() = events.showed()
        override fun onAdImpression() = events.impression()
        override fun onAdClicked() = events.clicked()
        override fun onAdPaid(value: AdValue) = events.paid(value.valueMicros / 1_000_000.0, value.currencyCode)
        override fun onAdDismissedFullScreenContent() = events.dismissed().also { over() }
        override fun onAdFailedToShowFullScreenContent(fullScreenContentError: FullScreenContentError) = events.failed(fullScreenContentError.code.name).also { over() }
    }

    /** Google's own test ads, for a debug build: tapping one's own real ads can end an AdMob account. */
    public companion object {
        public const val TEST_APP_ID: String = "ca-app-pub-3940256099942544~3347511713"
        public const val TEST_INTERSTITIAL: String = "ca-app-pub-3940256099942544/1033173712"
        public const val TEST_REWARDED: String = "ca-app-pub-3940256099942544/5224354917"
    }
}
