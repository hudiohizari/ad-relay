package dev.hizari.adrelay

import android.app.Application
import android.content.pm.ApplicationInfo
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Creates the ads of an app. Call it once, in `Application.onCreate`: it has to see the first Activity open.
 *
 * @param sources the ad networks in this app. Link cards are always there, under the name `links`.
 * @param defaults the rules shipped with the app, for a start on which remote config does not answer.
 * @param rules asks remote config for the rule texts, the general one first and the country's second. It may take its time.
 * @param rulesWait how long to wait for [rules] before [defaults] count. A later answer still counts from the next show.
 * @param track gets every event, for your analytics.
 * @param onConsent runs when the consent form was answered, was not needed or could not be loaded, and after each change. Read the
 * answer itself from the form's own SDK before you act on it.
 * @param debug writes each step to the log under the tag AdRelay, and shows mistakes in the rules on screen.
 */
public fun Ads(
    app: Application,
    sources: List<AdSource>,
    defaults: String = "{}",
    rules: suspend () -> List<String> = { emptyList() },
    rulesWait: Duration = 10.seconds,
    track: (event: String, details: Map<String, Any>) -> Unit = { _, _ -> },
    onConsent: () -> Unit = {},
    debug: Boolean = app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0,
): Ads = AdEngine(AndroidHost(app, debug), sources, defaults, track, onConsent).also { it.start(rulesWait, rules) }
