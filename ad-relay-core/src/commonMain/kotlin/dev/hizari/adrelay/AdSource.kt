package dev.hizari.adrelay

import kotlin.experimental.ExperimentalObjCName
import kotlin.native.ObjCName

/** What an ad opens over: the Activity on Android, the view controller on iOS. */
public expect open class Screen

/** Whether [now] is the screen that [before] was, perhaps made anew since. */
internal expect fun sameScreen(now: Screen, before: Screen): Boolean

/** An ad network. Implement it to add one of your own; its [name] is what the rules call it. */
public interface AdSource {
    /** The name in the rules, such as `admob`. */
    public val name: String

    /** Whether this source may ask for ads now, as far as the player's consent goes. */
    public val allowed: Boolean

    /** Whether it may show ads to a child. */
    public val forChildren: Boolean

    /**
     * Called on the main thread once the rules name this source and the game is in front. It is called again when the [audience]
     * changes, and before a later show while [allowed] is still false, so a start that failed can be tried again. No ad is asked for
     * before.
     */
    public fun start(screen: Screen, audience: Audience)

    /** Asks for one ad. Answer with [loaded] or [failed], once, on any thread. */
    public fun load(type: AdType, place: String, loaded: (LoadedAd) -> Unit, failed: (reason: String) -> Unit)
}

/** An ad ready to show, once. */
public interface LoadedAd {
    /** Puts the ad over [screen] and reports what happens to [events], on any thread. Called on the main thread. */
    public fun show(screen: Screen, events: AdEvents)
}

/** What an ad reports while it is up. */
public interface AdEvents {
    public fun showed()
    public fun impression()
    public fun clicked()

    /** What the ad earned, in units of [currency] and not in millionths. */
    public fun paid(amount: Double, currency: String)
    public fun rewarded()
    public fun dismissed()

    /** It could not be shown. Before [showed], the next source is asked. */
    public fun failed(reason: String)
}

/** A source with more than one ad id. An ad kept for one id is never used for another. */
public interface AdUnits {
    /** The id this source uses for [type] at [place]. */
    public fun unit(type: AdType, place: String): String
}

/** A consent form. A source that brings one implements this too, and the library finds it. In Swift it is `AdConsentForm`: Google has a `ConsentForm` there. */
@OptIn(ExperimentalObjCName::class)
@ObjCName(swiftName = "AdConsentForm")
public interface ConsentForm {
    /** Whether the law where the player is asks for consent, or that is still being found out. Sources that do not implement [ReadsConsent] stay out then. */
    public val needed: Boolean

    /** See [Ads.privacyOptions]. */
    public val privacyOptions: Boolean

    /** Opens the form again and calls [closed] when it is gone. */
    public fun showPrivacyOptions(screen: Screen, closed: () -> Unit)

    /** [changed] is to be called whenever the answer is known or has changed. */
    public fun onAnswer(changed: () -> Unit)
}

/** Marks a source that reads the consent form's answer by itself, so it may run where consent is needed. */
public interface ReadsConsent

/** Who is playing, for the ad networks. */
public data class Audience(
    /** Null: not known, and nothing is sent. Pass [Age.Child] when a game for children does not know it. */
    val age: Age? = null,
    /** The highest rating an ad may have; null leaves it to the network. */
    val maxRating: Rating? = null,
    /** False asks the networks for ads that do not follow the player around. */
    val personalised: Boolean = true,
)

public enum class Age { Child, Teen, Adult }

/** For everyone, with parental guidance, for teens, for adults. */
public enum class Rating { G, PG, T, MA }
