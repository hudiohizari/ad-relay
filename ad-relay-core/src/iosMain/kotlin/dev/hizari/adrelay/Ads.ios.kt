package dev.hizari.adrelay

import kotlin.experimental.ExperimentalNativeApi
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Creates the ads of an app. Call it once, on the main thread, before the game shows its first screen or as it does.
 *
 * @param sources the ad networks in this app, made in Swift. Link cards are always there, under the name `links`.
 * @param defaults the rules shipped with the app, for a start on which remote config does not answer.
 * @param rules asks remote config for the rule texts, the general one first and the country's second. It may take its time.
 * @param rulesWait how long to wait for [rules] before [defaults] count. A later answer still counts from the next show.
 * @param track gets every event, for your analytics.
 * @param onConsent runs when the consent form was answered, was not needed or could not be loaded, and after each change. Read the
 * answer itself from the form's own SDK before you act on it.
 * @param debug writes each step to the log with AdRelay in front, and shows mistakes in the rules on screen.
 */
@OptIn(ExperimentalNativeApi::class)
public fun Ads(
    sources: List<AdSource>,
    defaults: String = "{}",
    rules: suspend () -> List<String> = { emptyList() },
    rulesWait: Duration = 10.seconds,
    track: (event: String, details: Map<String, Any>) -> Unit = { _, _ -> },
    onConsent: () -> Unit = {},
    debug: Boolean = Platform.isDebugBinary,
): Ads {
    // A list from Swift hands over a new Kotlin object at each look, and the engine tells its sources apart by identity.
    val same = sources.toList()
    return AdEngine(IosHost(debug), same, defaults, track, onConsent).also { it.start(rulesWait, rules) }
}
