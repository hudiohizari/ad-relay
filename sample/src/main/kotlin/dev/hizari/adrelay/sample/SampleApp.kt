package dev.hizari.adrelay.sample

import android.app.Application
import dev.hizari.adrelay.Ads
import dev.hizari.adrelay.admob.AdMob
import dev.hizari.adrelay.yandex.Yandex

class SampleApp : Application() {
    val game = SampleGame()

    override fun onCreate() {
        super.onCreate()
        game.ads = Ads(
            app = this,
            sources = listOf(
                AdMob(AdMob.TEST_APP_ID, AdMob.TEST_INTERSTITIAL, AdMob.TEST_REWARDED),
                Yandex(Yandex.TEST_INTERSTITIAL, Yandex.TEST_REWARDED),
            ),
            rules = { game.rules() },
            track = { event, details -> game.track(event, details) },
        )
        game.ads.configure { language = game.language }
    }
}
