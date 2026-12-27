package dev.hizari.adrelay

/** A full-screen ad: one that may be closed after a while, or one watched for a reward. */
public enum class AdType(internal val key: String) {
    Interstitial("interstitial"),
    Rewarded("rewarded"),
}

/** How a show ended. */
public enum class Outcome {
    /** Something was on screen: an ad or a page of link cards. */
    Shown,

    /** No source had anything to show, or the phone is offline. */
    None,

    /** The wait was over before an ad came. The ad is kept for a later show. */
    Late,

    /** The player left the app, or the game called [Ads.cancel], while the show was still waiting. */
    Left,
}

/** When a reward is handed out. */
public enum class RewardWhen {
    /** The moment it is earned, with the ad still open. The safest choice: Android may end the app behind an open ad. */
    Earned,

    /** As the ad closes, just before `onClosed`. */
    Closed,
}

/**
 * The ads of one app. The game decides when an ad shows; the rules decide which source fills it.
 *
 * Create one per app with the `Ads(...)` function of your platform, or use [NoAds] in tests and previews. Every callback comes
 * on the main thread. [loading], [showing], [privacyOptions] and [canOfferRewarded] are Compose state.
 */
public interface Ads {
    /** The type of the ad a show is waiting for, for a spinner; null when nothing is. */
    public val loading: AdType?

    /** Whether an ad or a page of link cards lies over the game. */
    public val showing: Boolean

    /** Whether the law where the player is asks for a way to change their ad choices. Show a button for [showPrivacyOptions] then. */
    public val privacyOptions: Boolean

    /**
     * Shows an ad between two moments of the game, named by [place].
     *
     * [onClosed] always comes once. [next] then runs once when the game should go on: after an ad, without one, or when it came too
     * late. It does not run for [Outcome.Left], so nothing starts behind the player's back.
     */
    public fun showInterstitial(place: String, onClosed: (Outcome) -> Unit = {}, next: () -> Unit)

    /**
     * Shows an ad for a reward. [onRewarded] runs once if it was earned, at the moment [rewardWhen] names. [onNoAd] runs when there was
     * no ad or it came too late, never when the player left. [onClosed] always comes once.
     */
    public fun showRewarded(
        place: String,
        onRewarded: () -> Unit,
        onNoAd: () -> Unit = {},
        rewardWhen: RewardWhen = RewardWhen.Earned,
        onClosed: (Outcome) -> Unit = {},
    )

    /** An interstitial is soon to come at [place]: its ad loads now, so the player waits less. */
    public fun prepareInterstitial(place: String)

    /** Whether a rewarded ad can be offered at [place]: the phone is online and a source may have one. */
    public fun canOfferRewarded(place: String): Boolean

    /** Opens the form in which the player changes their ad choices. */
    public fun showPrivacyOptions()

    /** Ends a show that is still waiting, with [Outcome.Left]. Does nothing once an ad is open. */
    public fun cancel()

    /** Sets how the app's own ad pages look, read and behave. [set] runs again for every show; a second call replaces the first. */
    public fun configure(set: AdSettings.() -> Unit)

    /** Takes a new answer from remote config. It counts from the next show. */
    public fun rules(texts: List<String>)
}

/** Shows nothing and lets the game go on at once. */
public object NoAds : Ads {
    override val loading: AdType? = null
    override val showing: Boolean = false
    override val privacyOptions: Boolean = false

    override fun showInterstitial(place: String, onClosed: (Outcome) -> Unit, next: () -> Unit) {
        onClosed(Outcome.None)
        next()
    }

    override fun showRewarded(place: String, onRewarded: () -> Unit, onNoAd: () -> Unit, rewardWhen: RewardWhen, onClosed: (Outcome) -> Unit) {
        onClosed(Outcome.None)
        onNoAd()
    }

    override fun prepareInterstitial(place: String): Unit = Unit
    override fun canOfferRewarded(place: String): Boolean = false
    override fun showPrivacyOptions(): Unit = Unit
    override fun cancel(): Unit = Unit
    override fun configure(set: AdSettings.() -> Unit): Unit = Unit
    override fun rules(texts: List<String>): Unit = Unit
}
