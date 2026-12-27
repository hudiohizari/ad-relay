package dev.hizari.adrelay.sample

import androidx.compose.ui.window.ComposeUIViewController
import dev.hizari.adrelay.AdSource
import dev.hizari.adrelay.Ads
import platform.UIKit.UIViewController

/** The game's screen for Swift, which makes the ad networks. */
fun MainViewController(sources: List<AdSource>): UIViewController {
    val game = SampleGame()
    game.ads = Ads(
        sources = sources,
        rules = { game.rules() },
        track = { event, details -> game.track(event, details) },
    )
    game.ads.configure { language = game.language }
    return ComposeUIViewController { Sample(game) }
}
